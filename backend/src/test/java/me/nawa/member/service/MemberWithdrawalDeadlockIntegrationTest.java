package me.nawa.member.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import me.nawa.common.exception.BusinessException;
import me.nawa.config.MySqlSchemaExtension;
import me.nawa.member.exception.MemberErrorCode;
import me.nawa.member.mapper.MemberWithdrawalMapper;
import me.nawa.wallet.dto.request.StripeIntentCreateRequest;
import me.nawa.wallet.exception.WalletErrorCode;
import me.nawa.wallet.external.stripe.StripeClient;
import me.nawa.wallet.external.stripe.StripePaymentIntent;
import me.nawa.wallet.mapper.WalletLedgerMapper;
import me.nawa.wallet.mapper.WalletMapper;
import me.nawa.wallet.mapper.WalletTopupMapper;
import me.nawa.wallet.mapper.WalletTransferMapper;
import me.nawa.wallet.service.TopupService;
import me.nawa.wallet.service.TopupServiceImpl;
import me.nawa.wallet.service.WalletTransferService;
import me.nawa.wallet.util.TransactionNumberGenerator;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 회원 탈퇴(#256)가 같은 회원의 돈이 움직이는 요청과 겹쳐도 교착에 빠지지 않는지 실제 MySQL에서
 * 검증한다.
 *
 * <p>돈이 지갑을 거치는 경로는 회원 행을 두 시점 중 하나에서 공유 잠금으로 잡는다.
 * <ul>
 *   <li>지급형(정산 지급, QR 고객 결제): 지갑을 잠근 뒤 거래를 INSERT하고, 그 외래키
 *       ({@code wallet_transfers.initiator_member_id}) 검사가 회원 행을 공유 잠근다.</li>
 *   <li>참여형(약속 참여): 참가 행({@code appointment_members})을 INSERT하는 외래키 검사가 회원
 *       행을 먼저 공유 잠그고, 보증금을 걸며 지갑을 잠근다.</li>
 * </ul>
 * 탈퇴는 회원 행과 지갑을 모두 배타 잠금으로 잡는다. 실제 {@link WalletTransferService}로 두 경로의
 * 잠금 순서를 재현하고, 상대가 첫 잠금을 쥔 순간에 탈퇴를 끼워 넣는다.
 */
@ExtendWith(MySqlSchemaExtension.class)
@EnabledIfEnvironmentVariable(
    named = "RUN_MYSQL_INTEGRATION_TESTS",
    matches = "(?i)true"
)
class MemberWithdrawalDeadlockIntegrationTest {

    private static final long TIMEOUT_SECONDS = 10;
    private static final BigDecimal BALANCE = new BigDecimal("10000.0000");

    private static HikariDataSource dataSource;
    private static JdbcTemplate jdbcTemplate;
    private static TransactionTemplate moneyTransaction;
    private static WalletTransferService walletTransferService;
    private static MemberWithdrawalService withdrawalService;
    private static volatile PauseAfterWalletLocks pause;
    private static TopupServiceImpl topupService;
    private static final StripeClient stripeClient = Mockito.mock(StripeClient.class);
    /** 충전 생성이 충전 행을 넣고 지갑을 다시 읽기 직전에 멈출 곳. null이면 멈추지 않는다. */
    private static volatile CountDownLatch[] beforeWalletRecheck;

    private final List<Long> memberIds = new ArrayList<>();
    private final List<Long> itemIds = new ArrayList<>();

    @BeforeAll
    static void setUpDatabase() throws Exception {
        HikariConfig hikariConfig = new HikariConfig();
        hikariConfig.setDriverClassName(requiredEnvironment("DATABASE_DRIVER"));
        hikariConfig.setJdbcUrl(requiredEnvironment("DATABASE_URL"));
        hikariConfig.setUsername(requiredEnvironment("DATABASE_USERNAME"));
        hikariConfig.setPassword(requiredEnvironment("DATABASE_PASSWORD"));
        // 돈 트랜잭션 하나, 탈퇴 트랜잭션 하나, 검증용 조회 하나
        hikariConfig.setMaximumPoolSize(4);
        hikariConfig.setMinimumIdle(0);
        dataSource = new HikariDataSource(hikariConfig);

        SqlSessionFactoryBean factoryBean = new SqlSessionFactoryBean();
        factoryBean.setDataSource(dataSource);
        factoryBean.setConfigLocation(new ClassPathResource("mybatis-config.xml"));
        SqlSessionFactory sqlSessionFactory = factoryBean.getObject();
        sqlSessionFactory.getConfiguration().addMapper(WalletMapper.class);
        sqlSessionFactory.getConfiguration().addMapper(WalletTransferMapper.class);
        sqlSessionFactory.getConfiguration().addMapper(WalletLedgerMapper.class);
        sqlSessionFactory.getConfiguration().addMapper(MemberWithdrawalMapper.class);
        sqlSessionFactory.getConfiguration().addMapper(WalletTopupMapper.class);
        SqlSessionTemplate sqlSessionTemplate = new SqlSessionTemplate(sqlSessionFactory);
        WalletMapper walletMapper = sqlSessionTemplate.getMapper(WalletMapper.class);

        WalletMapper pausingWalletMapper = (WalletMapper) Proxy.newProxyInstance(
            WalletMapper.class.getClassLoader(),
            new Class<?>[] {WalletMapper.class},
            new PausingWalletMapper(walletMapper)
        );
        walletTransferService = new WalletTransferService(
            pausingWalletMapper,
            sqlSessionTemplate.getMapper(WalletTransferMapper.class),
            sqlSessionTemplate.getMapper(WalletLedgerMapper.class),
            new TransactionNumberGenerator()
        );
        DataSourceTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);
        // 운영의 @Transactional 기본값(MySQL REPEATABLE READ)
        moneyTransaction = new TransactionTemplate(transactionManager);
        TransactionTemplate defaultTransaction = new TransactionTemplate(transactionManager);
        TransactionTemplate readCommitted = new TransactionTemplate(transactionManager);
        readCommitted.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);

        // 스프링 프록시 대신 각 단계의 @Transactional을 그대로 옮겨 단계마다 트랜잭션을 연다
        MemberWithdrawalMapper withdrawalMapper = sqlSessionTemplate.getMapper(MemberWithdrawalMapper.class);
        MemberWithdrawalTransactions transactions =
            new MemberWithdrawalTransactions(withdrawalMapper, walletMapper) {
                @Override
                public boolean closeWallet(long memberId) {
                    return readCommitted.execute(status -> super.closeWallet(memberId));
                }

                @Override
                public void eraseIdentity(long memberId) {
                    defaultTransaction.executeWithoutResult(status -> super.eraseIdentity(memberId));
                }
            };
        // 이 테스트의 회원에게는 충전이 없어 Stripe 취소 단계가 할 일이 없다
        withdrawalService = new MemberWithdrawalServiceImpl(
            withdrawalMapper, walletMapper, transactions, Mockito.mock(TopupService.class));
        jdbcTemplate = new JdbcTemplate(dataSource);

        WalletMapper recheckPausingWalletMapper = (WalletMapper) Proxy.newProxyInstance(
            WalletMapper.class.getClassLoader(),
            new Class<?>[] {WalletMapper.class},
            (proxy, method, arguments) -> {
                CountDownLatch[] latches = beforeWalletRecheck;
                if (latches != null && method.getName().equals("findStatusForShare")) {
                    latches[0].countDown();
                    await(latches[1]);
                }
                try {
                    return method.invoke(walletMapper, arguments);
                } catch (InvocationTargetException exception) {
                    throw exception.getCause();
                }
            }
        );
        topupService = new TopupServiceImpl(
            recheckPausingWalletMapper,
            sqlSessionTemplate.getMapper(WalletTopupMapper.class),
            sqlSessionTemplate.getMapper(WalletTransferMapper.class),
            sqlSessionTemplate.getMapper(WalletLedgerMapper.class),
            stripeClient,
            new TransactionNumberGenerator()
        );
    }

    @AfterAll
    static void closeDatabase() {
        if (dataSource != null) {
            dataSource.close();
        }
    }

    @AfterEach
    void cleanUpTestData() {
        pause = null;
        beforeWalletRecheck = null;
        Mockito.reset(stripeClient);
        if (memberIds.isEmpty()) {
            return;
        }
        String members = String.join(", ", memberIds.stream().map(id -> "?").toList());
        Object[] ids = memberIds.toArray();
        jdbcTemplate.update(
            "DELETE e FROM wallet_ledger_entries e"
                + " JOIN wallets w ON w.wallet_id = e.wallet_id"
                + " JOIN wallet_owners o ON o.wallet_owner_id = w.wallet_owner_id"
                + " WHERE o.member_id IN (" + members + ")",
            ids
        );
        jdbcTemplate.update(
            "DELETE FROM wallet_transfers WHERE initiator_member_id IN (" + members + ")", ids);
        jdbcTemplate.update(
            "DELETE FROM appointment_members WHERE member_id IN (" + members + ")", ids);
        jdbcTemplate.update(
            "DELETE FROM appointments WHERE host_member_id IN (" + members + ")", ids);
        for (long itemId : itemIds) {
            jdbcTemplate.update("DELETE FROM explore_items WHERE item_id = ?", itemId);
        }
        jdbcTemplate.update(
            "DELETE t FROM wallet_topups t"
                + " JOIN wallets w ON w.wallet_id = t.wallet_id"
                + " JOIN wallet_owners o ON o.wallet_owner_id = w.wallet_owner_id"
                + " WHERE o.member_id IN (" + members + ")",
            ids
        );
        jdbcTemplate.update(
            "DELETE w FROM wallets w"
                + " JOIN wallet_owners o ON o.wallet_owner_id = w.wallet_owner_id"
                + " WHERE o.member_id IN (" + members + ")",
            ids
        );
        jdbcTemplate.update("DELETE FROM wallet_owners WHERE member_id IN (" + members + ")", ids);
        jdbcTemplate.update("DELETE FROM members WHERE member_id IN (" + members + ")", ids);
    }

    /**
     * 지급형: 회원이 자기 돈을 내보내는 송금이 두 지갑을 잠근 순간 탈퇴가 들어온다. 송금은 이어서
     * 거래를 INSERT하며 회원 행의 공유 잠금을 요구한다.
     */
    @Test
    void withdraw_whileTheMemberPaysOut_doesNotDeadlock() throws Exception {
        long memberId = createMember();
        long counterpartId = createMember();
        long walletId = createWallet(memberId, BALANCE);
        long counterpartWalletId = createWallet(counterpartId, BigDecimal.ZERO);

        PauseAfterWalletLocks barrier = new PauseAfterWalletLocks();
        pause = barrier;
        Outcomes outcomes = race(
            () -> moneyTransaction.execute(status -> {
                barrier.arm();
                return walletTransferService.transfer(
                    memberId, memberId, counterpartId, BALANCE, "탈퇴 교착 테스트");
            }),
            barrier.locked,
            barrier.release,
            memberId
        );

        outcomes.assertNoDeadlock();
        assertMoneyConserved(walletId, counterpartWalletId);
    }

    /**
     * 참여형: 회원이 약속 참가 행을 INSERT해 회원 행을 공유 잠근 순간 탈퇴가 들어온다. 참여는
     * 이어서 보증금을 걸며 지갑을 잠근다.
     */
    @Test
    void withdraw_whileTheMemberJoinsAnAppointment_doesNotDeadlock() throws Exception {
        long memberId = createMember();
        long counterpartId = createMember();
        long walletId = createWallet(memberId, BALANCE);
        long counterpartWalletId = createWallet(counterpartId, BigDecimal.ZERO);
        long appointmentId = createAppointment(counterpartId);

        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Outcomes outcomes = race(
            () -> moneyTransaction.execute(status -> {
                insert("appointment_members", "appointment_member_id", Map.of(
                    "appointment_id", appointmentId,
                    "member_id", memberId,
                    "membership_status", "PENDING"
                ));
                locked.countDown();
                await(release);
                return walletTransferService.transfer(
                    memberId, memberId, counterpartId, BALANCE, "탈퇴 교착 테스트");
            }),
            locked,
            release,
            memberId
        );

        outcomes.assertNoDeadlock();
        assertMoneyConserved(walletId, counterpartWalletId);
    }

    /**
     * 돈 트랜잭션이 첫 잠금을 쥘 때까지 기다린 뒤 탈퇴를 시작하고, 탈퇴가 잠금 앞에서 기다리기
     * 시작할 시간을 준 다음 돈 트랜잭션을 이어 가게 한다.
     *
     * <p>접속 계정에는 잠금 대기를 보여 주는 뷰(PROCESS 권한)를 읽을 권한이 없어서 DB에 물어볼 수
     * 없다. 시간이 모자라 탈퇴가 아직 잠금을 요청하지 못했다면 겹침이 생기지 않아 교착을 못 잡고
     * 지나갈 뿐 실패하지는 않는다.
     */
    /**
     * 충전 생성은 지갑 상태를 잠그지 않고 확인한 뒤 Stripe를 부른다. 그동안 탈퇴가 끝나면, 충전 행을 넣은 뒤의
     * 잠금 읽기가 닫힌 지갑을 보고 충전을 롤백해야 한다. 아니면 닫힌 지갑에 결제할 수 있는 충전이 남는다.
     */
    @Test
    void createTopup_whileWithdrawalClosesTheWallet_leavesNoTopup() throws Exception {
        long memberId = createMember();
        long walletId = createWallet(memberId, BigDecimal.ZERO);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Mockito.when(stripeClient.createPaymentIntent(Mockito.any(), Mockito.anyString())).thenAnswer(invocation -> {
                executor.submit(() -> withdrawalService.withdraw(memberId)).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                return new StripePaymentIntent("pi_" + UUID.randomUUID(), "secret", "requires_payment_method");
            });

            BusinessException exception = assertThrows(BusinessException.class,
                () -> createTopup(memberId));

            assertEquals(WalletErrorCode.STRIPE_WALLET_NOT_ACTIVE, exception.getErrorCode());
            assertEquals("CLOSED", jdbcTemplate.queryForObject(
                "SELECT wallet_status FROM wallets WHERE wallet_id = ?", String.class, walletId));
            assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM wallet_topups WHERE wallet_id = ?", Integer.class, walletId));
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * 반대 순서: 충전 행이 먼저 들어가면 그 외래키 검사가 지갑에 공유 잠금을 쥔다. 탈퇴는 지갑을 잠그려다
     * 충전의 커밋을 기다리고, 커밋된 충전을 보고 막혀야 한다. 둘 다 교착 없이 끝나야 한다.
     */
    @Test
    void withdraw_whileATopupIsBeingCreated_waitsAndIsBlocked() throws Exception {
        long memberId = createMember();
        long walletId = createWallet(memberId, BigDecimal.ZERO);
        Mockito.when(stripeClient.createPaymentIntent(Mockito.any(), Mockito.anyString()))
            .thenReturn(new StripePaymentIntent("pi_" + UUID.randomUUID(), "secret", "requires_payment_method"));
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        beforeWalletRecheck = new CountDownLatch[] {inserted, release};

        Outcomes outcomes = race(() -> {
            createTopup(memberId);
            return null;
        }, inserted, release, memberId);

        outcomes.assertNoDeadlock();
        assertNull(outcomes.money(), () -> "충전 생성이 실패했다: " + outcomes.money());
        assertTrue(outcomes.withdrawal() instanceof BusinessException
                && ((BusinessException) outcomes.withdrawal()).getErrorCode() == MemberErrorCode.WITHDRAWAL_BLOCKED,
            () -> "탈퇴가 충전을 보고 막혀야 한다: " + outcomes.withdrawal());
        assertEquals("ACTIVE", jdbcTemplate.queryForObject(
            "SELECT wallet_status FROM wallets WHERE wallet_id = ?", String.class, walletId));
    }

    /** 운영의 {@code @Transactional}(REPEATABLE READ)처럼 충전 생성을 한 트랜잭션에서 실행한다. */
    private static void createTopup(long memberId) {
        moneyTransaction.executeWithoutResult(status -> topupService.createStripeIntent(
            memberId, UUID.randomUUID().toString(), new StripeIntentCreateRequest(new BigDecimal("10000"), "KRW")));
    }

    private Outcomes race(
        Callable<Long> money,
        CountDownLatch moneyLocked,
        CountDownLatch releaseMoney,
        long memberId
    ) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Long> moneyResult = executor.submit(money);
            assertTrue(moneyLocked.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "돈 트랜잭션이 잠금을 쥐지 못했다");

            Future<Long> withdrawalResult = executor.submit(() -> {
                withdrawalService.withdraw(memberId);
                return null;
            });
            Thread.sleep(300);
            releaseMoney.countDown();

            return new Outcomes(failureOf(moneyResult), failureOf(withdrawalResult));
        } finally {
            releaseMoney.countDown();
            executor.shutdownNow();
        }
    }

    private static Throwable failureOf(Future<Long> future) throws Exception {
        try {
            future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException exception) {
            return exception.getCause();
        }
    }

    private void assertMoneyConserved(long walletId, long counterpartWalletId) {
        BigDecimal total = balanceOf(walletId).add(balanceOf(counterpartWalletId));
        assertEquals(0, BALANCE.compareTo(total), "두 지갑 잔액의 합이 처음과 같아야 한다");
    }

    private BigDecimal balanceOf(long walletId) {
        return jdbcTemplate.queryForObject(
            "SELECT available_balance FROM wallets WHERE wallet_id = ?", BigDecimal.class, walletId);
    }

    private long createMember() {
        long memberId = insert("members", "member_id", Map.of(
            "display_name", "withdrawal-deadlock-it",
            "preferred_language", "en",
            "member_status", "ACTIVE"
        ));
        memberIds.add(memberId);
        return memberId;
    }

    private static long createWallet(long memberId, BigDecimal balance) {
        long walletOwnerId = insert("wallet_owners", "wallet_owner_id", Map.of(
            "member_id", memberId,
            "owner_type", "MEMBER"
        ));
        return insert("wallets", "wallet_id", Map.of(
            "wallet_owner_id", walletOwnerId,
            "currency_code", "KRW",
            "available_balance", balance,
            "wallet_status", "ACTIVE"
        ));
    }

    private long createAppointment(long hostMemberId) {
        long itemId = insert("explore_items", "item_id", Map.of(
            "created_by", hostMemberId,
            "reviewed_by", hostMemberId,
            "item_type", "PLACE",
            "approval_status", "APPROVED",
            "visibility_status", "VISIBLE",
            "reviewed_at", LocalDateTime.now()
        ));
        itemIds.add(itemId);
        return insert("appointments", "appointment_id", Map.of(
            "item_id", itemId,
            "host_member_id", hostMemberId,
            "language_code", "en",
            "appointment_name", "withdrawal-deadlock-it-" + UUID.randomUUID(),
            "max_members", 4,
            "deposit_amount", BALANCE,
            "appointment_status", "RECRUITING",
            "activity_start_at", LocalDateTime.now().plusDays(1),
            "activity_end_at", LocalDateTime.now().plusDays(1).plusHours(2)
        ));
    }

    private static long insert(String table, String keyColumn, Map<String, ?> values) {
        return new SimpleJdbcInsert(dataSource)
            .withTableName(table)
            .usingColumns(values.keySet().toArray(String[]::new))
            .usingGeneratedKeyColumns(keyColumn)
            .executeAndReturnKey(values)
            .longValue();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Barrier timed out");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is required for MySQL integration tests");
        }
        return value;
    }

    /** 업무 규칙에 따른 실패({@link BusinessException})는 괜찮다. 그 밖의 실패는 교착이나 잠금 오류다. */
    private record Outcomes(Throwable money, Throwable withdrawal) {
        void assertNoDeadlock() {
            for (Throwable failure : new Throwable[] {money, withdrawal}) {
                if (failure != null && !(failure instanceof BusinessException)) {
                    fail("돈 트랜잭션=" + describe(money) + ", 탈퇴=" + describe(withdrawal), failure);
                }
            }
        }

        private static String describe(Throwable failure) {
            return failure == null ? "성공" : failure.getClass().getSimpleName();
        }
    }

    /** 송금이 두 지갑을 모두 잠근 직후(lockInOrder의 두 번째 잠금 뒤)에 그 스레드를 세운다. */
    private static final class PausingWalletMapper implements InvocationHandler {
        private final WalletMapper target;

        private PausingWalletMapper(WalletMapper target) {
            this.target = target;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] arguments) throws Throwable {
            Object result;
            try {
                result = method.invoke(target, arguments);
            } catch (InvocationTargetException exception) {
                throw exception.getCause();
            }
            PauseAfterWalletLocks barrier = pause;
            if (barrier != null && "findByWalletIdForUpdate".equals(method.getName())) {
                barrier.afterWalletLock();
            }
            return result;
        }
    }

    private static final class PauseAfterWalletLocks {
        private final CountDownLatch locked = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private volatile Thread owner;
        private int walletLocks;

        private void arm() {
            owner = Thread.currentThread();
        }

        private void afterWalletLock() {
            if (Thread.currentThread() != owner || ++walletLocks != 2) {
                return;
            }
            locked.countDown();
            await(release);
        }
    }
}
