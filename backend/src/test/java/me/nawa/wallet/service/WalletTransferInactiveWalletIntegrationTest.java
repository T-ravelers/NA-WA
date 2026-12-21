package me.nawa.wallet.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import me.nawa.common.exception.BusinessException;
import me.nawa.config.MySqlSchemaExtension;
import me.nawa.wallet.exception.WalletErrorCode;
import me.nawa.wallet.mapper.WalletLedgerMapper;
import me.nawa.wallet.mapper.WalletMapper;
import me.nawa.wallet.mapper.WalletTransferMapper;
import me.nawa.wallet.util.TransactionNumberGenerator;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 송금이 지갑 상태를 확인한 뒤 잠그기 전에 그 지갑이 닫히면, 송금이 닫힌 지갑으로 돈을 옮기지
 * 않고 실패하는지 실제 MySQL에서 검증한다.
 *
 * 회원 탈퇴(#256)는 지갑을 닫는 것으로 돈이 더 들어오지 못하게 막는다. 그런데 송금은 잠그지 않는
 * 조회로 상태를 본 다음 지갑을 잠그므로, 그 사이에 탈퇴가 커밋되면 상태 확인을 이미 통과한 송금이
 * 닫힌 지갑에 입금할 수 있다. 시간에 기대지 않으려고 {@link WalletMapper}를 프록시로 감싸,
 * 수취인 지갑의 상태 조회 직후에 송금 스레드를 세우고 그동안 지갑을 닫는다.
 */
@ExtendWith(MySqlSchemaExtension.class)
@EnabledIfEnvironmentVariable(
    named = "RUN_MYSQL_INTEGRATION_TESTS",
    matches = "(?i)true"
)
class WalletTransferInactiveWalletIntegrationTest {

    private static final long TIMEOUT_SECONDS = 10;
    private static final BigDecimal PAYER_BALANCE = new BigDecimal("100000.0000");
    private static final BigDecimal AMOUNT = new BigDecimal("10000.0000");

    private static HikariDataSource dataSource;
    private static JdbcTemplate jdbcTemplate;
    private static TransactionTemplate transactionTemplate;
    private static WalletTransferService walletTransferService;
    private static volatile PauseAfterStatusCheck pause;

    private final List<Long> memberIds = new ArrayList<>();

    @BeforeAll
    static void setUpDatabase() throws Exception {
        HikariConfig hikariConfig = new HikariConfig();
        hikariConfig.setDriverClassName(requiredEnvironment("DATABASE_DRIVER"));
        hikariConfig.setJdbcUrl(requiredEnvironment("DATABASE_URL"));
        hikariConfig.setUsername(requiredEnvironment("DATABASE_USERNAME"));
        hikariConfig.setPassword(requiredEnvironment("DATABASE_PASSWORD"));
        // 송금 트랜잭션 하나와, 그 사이에 지갑을 닫는 자동 커밋 갱신 하나가 동시에 커넥션을 쥔다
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
        SqlSessionTemplate sqlSessionTemplate = new SqlSessionTemplate(sqlSessionFactory);

        WalletMapper walletMapper = (WalletMapper) Proxy.newProxyInstance(
            WalletMapper.class.getClassLoader(),
            new Class<?>[] {WalletMapper.class},
            new PausingWalletMapper(sqlSessionTemplate.getMapper(WalletMapper.class))
        );
        walletTransferService = new WalletTransferService(
            walletMapper,
            sqlSessionTemplate.getMapper(WalletTransferMapper.class),
            sqlSessionTemplate.getMapper(WalletLedgerMapper.class),
            new TransactionNumberGenerator()
        );
        // 운영의 @Transactional 기본값(MySQL REPEATABLE READ)과 같은 조건이다
        transactionTemplate = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        jdbcTemplate = new JdbcTemplate(dataSource);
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
        if (memberIds.isEmpty()) {
            return;
        }
        String placeholders = String.join(", ", memberIds.stream().map(id -> "?").toList());
        Object[] ids = memberIds.toArray();
        jdbcTemplate.update(
            "DELETE e FROM wallet_ledger_entries e"
                + " JOIN wallets w ON w.wallet_id = e.wallet_id"
                + " JOIN wallet_owners o ON o.wallet_owner_id = w.wallet_owner_id"
                + " WHERE o.member_id IN (" + placeholders + ")",
            ids
        );
        jdbcTemplate.update(
            "DELETE FROM wallet_transfers WHERE initiator_member_id IN (" + placeholders + ")",
            ids
        );
        jdbcTemplate.update(
            "DELETE w FROM wallets w"
                + " JOIN wallet_owners o ON o.wallet_owner_id = w.wallet_owner_id"
                + " WHERE o.member_id IN (" + placeholders + ")",
            ids
        );
        jdbcTemplate.update(
            "DELETE FROM wallet_owners WHERE member_id IN (" + placeholders + ")",
            ids
        );
        jdbcTemplate.update("DELETE FROM members WHERE member_id IN (" + placeholders + ")", ids);
    }

    @Test
    void transfer_fails_whenPayeeWalletIsClosedAfterStatusCheck() throws Exception {
        long payerMemberId = createMember("송금인");
        long payeeMemberId = createMember("탈퇴하는 수취인");
        long payerWalletId = createActiveWallet(payerMemberId, PAYER_BALANCE);
        long payeeWalletId = createActiveWallet(payeeMemberId, BigDecimal.ZERO);

        Throwable failure = transferWhile(
            payerMemberId,
            payeeMemberId,
            () -> jdbcTemplate.update(
                "UPDATE wallets SET wallet_status = 'CLOSED' WHERE wallet_id = ?", payeeWalletId
            )
        );

        assertWalletNotActive(failure);
        assertNothingMoved(payerMemberId, payerWalletId, payeeWalletId);
    }

    @Test
    void transfer_fails_whenPayeeWalletIsSoftDeletedAfterStatusCheck() throws Exception {
        long payerMemberId = createMember("송금인");
        long payeeMemberId = createMember("탈퇴하는 수취인");
        long payerWalletId = createActiveWallet(payerMemberId, PAYER_BALANCE);
        long payeeWalletId = createActiveWallet(payeeMemberId, BigDecimal.ZERO);

        Throwable failure = transferWhile(
            payerMemberId,
            payeeMemberId,
            () -> jdbcTemplate.update(
                "UPDATE wallets SET deleted_at = NOW() WHERE wallet_id = ?", payeeWalletId
            )
        );

        assertWalletNotActive(failure);
        assertNothingMoved(payerMemberId, payerWalletId, payeeWalletId);
    }

    /**
     * 수취인 지갑의 상태 조회가 끝난 순간 송금 스레드를 세우고, {@code closeWallet}을 자동 커밋으로
     * 실행한 뒤 송금을 이어 가게 한다. 송금이 던진 예외를 돌려주고, 성공하면 {@code null}이다.
     */
    private Throwable transferWhile(long payerMemberId, long payeeMemberId, Runnable closeWallet)
        throws Exception {
        PauseAfterStatusCheck barrier = new PauseAfterStatusCheck(payeeMemberId);
        pause = barrier;

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Long> transfer = executor.submit(() -> transactionTemplate.execute(
                status -> walletTransferService.transfer(
                    payerMemberId, payerMemberId, payeeMemberId, AMOUNT, "탈퇴 경쟁 테스트"
                )
            ));
            assertTrue(barrier.awaitChecked(), "송금이 수취인 지갑 상태를 확인하지 않았다");
            closeWallet.run();
            barrier.release();
            try {
                transfer.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                return null;
            } catch (ExecutionException exception) {
                return exception.getCause();
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private static void assertWalletNotActive(Throwable failure) {
        BusinessException exception = assertInstanceOf(
            BusinessException.class,
            failure,
            "닫힌 지갑으로의 송금은 지갑 상태 오류로 실패해야 한다 — 성공(null)이나 500이 아니라"
        );
        assertEquals(WalletErrorCode.SETTLEMENT_WALLET_NOT_ACTIVE, exception.getErrorCode());
    }

    private void assertNothingMoved(long payerMemberId, long payerWalletId, long payeeWalletId) {
        assertEquals(0, PAYER_BALANCE.compareTo(balanceOf(payerWalletId)), "송금인 잔액이 그대로여야 한다");
        assertEquals(0, BigDecimal.ZERO.compareTo(balanceOf(payeeWalletId)), "닫힌 지갑에 돈이 들어가면 안 된다");
        Integer transfers = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM wallet_transfers WHERE initiator_member_id = ?",
            Integer.class,
            payerMemberId
        );
        assertEquals(0, transfers, "실패한 송금은 거래를 남기지 않아야 한다");
    }

    private BigDecimal balanceOf(long walletId) {
        return jdbcTemplate.queryForObject(
            "SELECT available_balance FROM wallets WHERE wallet_id = ?", BigDecimal.class, walletId
        );
    }

    private long createMember(String displayName) {
        jdbcTemplate.update(
            "INSERT INTO members (display_name, preferred_language, member_status)"
                + " VALUES (?, 'en', 'ACTIVE')",
            displayName
        );
        long memberId = jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        memberIds.add(memberId);
        return memberId;
    }

    private long createActiveWallet(long memberId, BigDecimal balance) {
        jdbcTemplate.update(
            "INSERT INTO wallet_owners (member_id, owner_type) VALUES (?, 'MEMBER')", memberId
        );
        long walletOwnerId = jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbcTemplate.update(
            "INSERT INTO wallets (wallet_owner_id, currency_code, available_balance, wallet_status)"
                + " VALUES (?, 'KRW', ?, 'ACTIVE')",
            walletOwnerId, balance
        );
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is required for MySQL integration tests");
        }
        return value;
    }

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
            PauseAfterStatusCheck barrier = pause;
            if (barrier != null
                && "findByMemberId".equals(method.getName())
                && arguments != null
                && arguments.length == 1
                && Long.valueOf(barrier.payeeMemberId).equals(arguments[0])) {
                barrier.awaitReleaseAfterCheck();
            }
            return result;
        }
    }

    private static final class PauseAfterStatusCheck {
        private final long payeeMemberId;
        private final CountDownLatch checked = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        private PauseAfterStatusCheck(long payeeMemberId) {
            this.payeeMemberId = payeeMemberId;
        }

        private boolean awaitChecked() throws InterruptedException {
            return checked.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        private void awaitReleaseAfterCheck() throws InterruptedException {
            checked.countDown();
            if (!release.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Status check barrier timed out");
            }
        }

        private void release() {
            release.countDown();
        }
    }
}
