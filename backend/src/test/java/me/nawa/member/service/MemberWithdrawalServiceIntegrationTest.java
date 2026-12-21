package me.nawa.member.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import me.nawa.auth.exception.AuthErrorCode;
import me.nawa.common.exception.BusinessException;
import me.nawa.config.MySqlSchemaExtension;
import me.nawa.member.domain.WithdrawalBlocker;
import me.nawa.member.exception.MemberErrorCode;
import me.nawa.member.mapper.MemberMapper;
import me.nawa.member.mapper.MemberWithdrawalMapper;
import me.nawa.notification.mapper.PushSubscriptionMapper;
import me.nawa.wallet.mapper.WalletMapper;
import me.nawa.wallet.mapper.WalletTopupMapper;
import me.nawa.wallet.service.TopupService;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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
 * 회원 탈퇴(#256)가 실제 MySQL에서 막는 항목을 판정하고, 통과하면 개인정보를 지우는지 검증한다.
 *
 * <p>각 테스트는 트랜잭션 하나 안에서 고정 데이터를 넣고 탈퇴를 실행한 뒤 롤백한다. 탈퇴는 막는
 * 항목을 판정하기 전에는 아무것도 쓰지 않으므로, 막힌 경우에도 같은 트랜잭션 안에서 "아무것도
 * 바뀌지 않았다"를 확인할 수 있다.
 */
@ExtendWith(MySqlSchemaExtension.class)
@EnabledIfEnvironmentVariable(
    named = "RUN_MYSQL_INTEGRATION_TESTS",
    matches = "(?i)true"
)
class MemberWithdrawalServiceIntegrationTest {

    private static HikariDataSource dataSource;
    private static JdbcTemplate jdbcTemplate;
    private static TransactionTemplate transactionTemplate;
    private static MemberWithdrawalService service;
    private static MemberMapper memberMapper;
    private static PushSubscriptionMapper pushSubscriptionMapper;
    private static WalletTopupMapper walletTopupMapper;
    private static final TopupService topupService = Mockito.mock(TopupService.class);

    @BeforeAll
    static void setUpDatabase() throws Exception {
        HikariConfig hikariConfig = new HikariConfig();
        hikariConfig.setDriverClassName(requiredEnvironment("DATABASE_DRIVER"));
        hikariConfig.setJdbcUrl(requiredEnvironment("DATABASE_URL"));
        hikariConfig.setUsername(requiredEnvironment("DATABASE_USERNAME"));
        hikariConfig.setPassword(requiredEnvironment("DATABASE_PASSWORD"));
        hikariConfig.setMaximumPoolSize(2);
        hikariConfig.setMinimumIdle(0);
        dataSource = new HikariDataSource(hikariConfig);

        SqlSessionFactoryBean factoryBean = new SqlSessionFactoryBean();
        factoryBean.setDataSource(dataSource);
        factoryBean.setConfigLocation(new ClassPathResource("mybatis-config.xml"));
        SqlSessionFactory sqlSessionFactory = factoryBean.getObject();
        sqlSessionFactory.getConfiguration().addMapper(MemberWithdrawalMapper.class);
        sqlSessionFactory.getConfiguration().addMapper(MemberMapper.class);
        sqlSessionFactory.getConfiguration().addMapper(WalletMapper.class);
        sqlSessionFactory.getConfiguration().addMapper(PushSubscriptionMapper.class);
        sqlSessionFactory.getConfiguration().addMapper(WalletTopupMapper.class);
        SqlSessionTemplate sqlSessionTemplate = new SqlSessionTemplate(sqlSessionFactory);

        MemberWithdrawalMapper withdrawalMapper = sqlSessionTemplate.getMapper(MemberWithdrawalMapper.class);
        WalletMapper walletMapper = sqlSessionTemplate.getMapper(WalletMapper.class);
        // 두 단계가 이 테스트의 롤백 트랜잭션 하나 안에서 돈다. 단계별 트랜잭션은 교착 테스트가 본다
        service = new MemberWithdrawalServiceImpl(
            withdrawalMapper,
            walletMapper,
            new MemberWithdrawalTransactions(withdrawalMapper, walletMapper),
            topupService
        );
        memberMapper = sqlSessionTemplate.getMapper(MemberMapper.class);
        pushSubscriptionMapper = sqlSessionTemplate.getMapper(PushSubscriptionMapper.class);
        walletTopupMapper = sqlSessionTemplate.getMapper(WalletTopupMapper.class);
        // 1단계 closeWallet의 @Transactional(isolation = READ_COMMITTED)과 같은 조건이다
        transactionTemplate = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        jdbcTemplate = new JdbcTemplate(dataSource);
    }

    /** 기본은 Stripe가 결제 대기 충전을 모두 취소해 주는 경우다. TopupServiceImplTest가 실제 처리를 본다. */
    @BeforeEach
    void stripeCancelsEveryQuotedTopup() {
        Mockito.reset(topupService);
        Mockito.doAnswer(invocation -> jdbcTemplate.update(
            "UPDATE wallet_topups t"
                + " JOIN wallets w ON w.wallet_id = t.wallet_id"
                + " JOIN wallet_owners o ON o.wallet_owner_id = w.wallet_owner_id"
                + " SET t.topup_status = 'CANCELLED', t.provider_status = 'canceled'"
                + " WHERE o.member_id = ? AND t.topup_status IN ('QUOTED', 'FAILED')",
            (Long) invocation.getArgument(0)
        )).when(topupService).cancelPayableTopups(Mockito.anyLong());
    }

    @AfterAll
    static void closeDatabase() {
        if (dataSource != null) {
            dataSource.close();
        }
    }

    @Test
    void withdraw_closesWalletAndErasesIdentity() {
        inRollback(() -> {
            long memberId = createMember();
            long walletId = createWallet(memberId, BigDecimal.ZERO);
            insert("social_accounts", "social_account_id", Map.of(
                "member_id", memberId,
                "provider", "google",
                "provider_user_id", "withdrawal-it-" + UUID.randomUUID(),
                "connected_at", LocalDateTime.now()
            ));
            insert("push_subscriptions", "push_subscription_id", Map.of(
                "member_id", memberId,
                "endpoint", "https://fcm.googleapis.com/fcm/send/" + UUID.randomUUID(),
                "p256dh", "p256dh",
                "auth_secret", "auth",
                "language_code", "en"
            ));
            long activeQrId = createQrCode(walletId, "ACTIVE");
            long completedQrId = createCompletedQrCode(walletId, memberId);

            service.withdraw(memberId);

            Map<String, Object> member = jdbcTemplate.queryForMap(
                "SELECT member_status, display_name, profile_image_url, nationality_code"
                    + " FROM members WHERE member_id = ?",
                memberId
            );
            assertEquals("WITHDRAWN", member.get("member_status"));
            assertEquals(MemberWithdrawalTransactions.WITHDRAWN_DISPLAY_NAME, member.get("display_name"));
            assertEquals(null, member.get("profile_image_url"));
            assertEquals(null, member.get("nationality_code"));
            assertEquals("CLOSED", queryString(
                "SELECT wallet_status FROM wallets WHERE wallet_id = ?", walletId));
            assertEquals(0, count("SELECT COUNT(*) FROM social_accounts WHERE member_id = ?", memberId));
            assertEquals(0, count("SELECT COUNT(*) FROM push_subscriptions WHERE member_id = ?", memberId));
            assertEquals("CANCELLED", qrStatus(activeQrId));
            assertEquals("COMPLETED", qrStatus(completedQrId), "끝난 결제 기록은 건드리지 않는다");
        });
    }

    @Test
    void withdraw_letsTheSameSocialAccountSignUpAgain() {
        inRollback(() -> {
            String providerUserId = "withdrawal-it-" + UUID.randomUUID();
            long memberId = createMember();
            createWallet(memberId, BigDecimal.ZERO);
            insert("social_accounts", "social_account_id", Map.of(
                "member_id", memberId,
                "provider", "google",
                "provider_user_id", providerUserId,
                "connected_at", LocalDateTime.now()
            ));

            service.withdraw(memberId);

            // (provider, provider_user_id) UNIQUE가 막지 않아야 같은 계정이 새 회원으로 가입한다
            long newMemberId = createMember();
            insert("social_accounts", "social_account_id", Map.of(
                "member_id", newMemberId,
                "provider", "google",
                "provider_user_id", providerUserId,
                "connected_at", LocalDateTime.now()
            ));
            assertEquals(1, count(
                "SELECT COUNT(*) FROM social_accounts WHERE member_id = ?", newMemberId));
        });
    }

    @Test
    void withdraw_isIdempotent() {
        inRollback(() -> {
            long memberId = createMember();
            createWallet(memberId, BigDecimal.ZERO);

            service.withdraw(memberId);
            service.withdraw(memberId);

            assertEquals("WITHDRAWN", queryString(
                "SELECT member_status FROM members WHERE member_id = ?", memberId));
        });
    }

    @Test
    void withdraw_finishes_whenAnEarlierAttemptOnlyClosedTheWallet() {
        inRollback(() -> {
            long memberId = createMember();
            long walletId = createWallet(memberId, BigDecimal.ZERO);
            // 1단계(지갑 닫기)만 커밋되고 2단계(식별 정보 지우기)가 실패한 상태
            jdbcTemplate.update("UPDATE wallets SET wallet_status = 'CLOSED' WHERE wallet_id = ?", walletId);

            service.withdraw(memberId);

            assertEquals("WITHDRAWN", queryString(
                "SELECT member_status FROM members WHERE member_id = ?", memberId));
        });
    }

    // Stripe가 취소를 거절했거나(이미 결제 진행 중) 취소 뒤 새 충전이 생긴 경우
    @Test
    void withdraw_isBlocked_whenAQuotedTopupSurvivesStripeCancellation() {
        Mockito.reset(topupService);
        inRollback(() -> {
            long memberId = createMember();
            long walletId = createWallet(memberId, BigDecimal.ZERO);
            createTopup(walletId, "requires_payment_method");

            BusinessException exception =
                assertThrows(BusinessException.class, () -> service.withdraw(memberId));

            assertEquals(MemberErrorCode.WITHDRAWAL_BLOCKED, exception.getErrorCode());
            assertEquals("ACTIVE", queryString(
                "SELECT wallet_status FROM wallets WHERE wallet_id = ?", walletId));
            assertEquals("ACTIVE", queryString(
                "SELECT member_status FROM members WHERE member_id = ?", memberId));
        });
    }

    // 결제에 실패한 충전도 Stripe에서는 다시 결제할 수 있다. 조회 API에는 보이지 않지만 1단계는 막는다
    @Test
    void withdraw_isBlocked_whenAFailedTopupSurvivesStripeCancellation() {
        Mockito.reset(topupService);
        inRollback(() -> {
            long memberId = createMember();
            long walletId = createWallet(memberId, BigDecimal.ZERO);
            long topupId = createTopup(walletId, "requires_payment_method");
            jdbcTemplate.update("UPDATE wallet_topups SET topup_status = 'FAILED' WHERE topup_id = ?", topupId);

            assertEquals(List.of(), service.getBlockers(memberId).getBlockers());
            BusinessException exception =
                assertThrows(BusinessException.class, () -> service.withdraw(memberId));

            assertEquals(MemberErrorCode.WITHDRAWAL_BLOCKED, exception.getErrorCode());
            assertEquals("ACTIVE", queryString(
                "SELECT wallet_status FROM wallets WHERE wallet_id = ?", walletId));
        });
    }

    @Test
    void withdraw_leavesTopupsAlone_whenSomethingElseBlocks() {
        inRollback(() -> {
            long memberId = createMember();
            long walletId = createWallet(memberId, BigDecimal.ONE);
            createTopup(walletId, "requires_payment_method");

            assertThrows(BusinessException.class, () -> service.withdraw(memberId));

            Mockito.verify(topupService, Mockito.never()).cancelPayableTopups(Mockito.anyLong());
        });
    }

    // 탈퇴가 Stripe에서 취소할 대상: 아직 결제할 수 있는 충전(QUOTED·FAILED)만
    @Test
    void payableTopups_areQuotedAndFailedOnly() {
        inRollback(() -> {
            long memberId = createMember();
            long walletId = createWallet(memberId, BigDecimal.ZERO);
            long quoted = createTopup(walletId, "requires_payment_method");
            long failed = createTopup(walletId, "requires_payment_method");
            long cancelled = createTopup(walletId, "canceled");
            jdbcTemplate.update("UPDATE wallet_topups SET topup_status = 'FAILED' WHERE topup_id = ?", failed);
            jdbcTemplate.update("UPDATE wallet_topups SET topup_status = 'CANCELLED' WHERE topup_id = ?", cancelled);

            assertEquals(List.of(quoted, failed), walletTopupMapper.findPayableByWalletIdForUpdate(walletId).stream()
                .map(topup -> topup.getTopupId()).toList());
        });
    }

    @Test
    void pushSubscription_isNotRecreatedAfterWithdrawal() {
        inRollback(() -> {
            long memberId = createMember();
            createWallet(memberId, BigDecimal.ZERO);
            String endpoint = "https://fcm.googleapis.com/fcm/send/" + UUID.randomUUID();
            pushSubscriptionMapper.upsert(memberId, endpoint, "p256dh", "auth", "en");
            assertEquals(1, count("SELECT COUNT(*) FROM push_subscriptions WHERE member_id = ?", memberId));

            service.withdraw(memberId);
            // 남은 access 토큰으로 앱이 다시 구독해도 들어가지 않는다
            pushSubscriptionMapper.upsert(memberId, endpoint, "p256dh", "auth", "en");

            assertEquals(0, count("SELECT COUNT(*) FROM push_subscriptions WHERE member_id = ?", memberId));
        });
    }

    @Test
    void getBlockers_isEmpty_whenNothingIsOpen() {
        inRollback(() -> {
            long memberId = createMember();
            createWallet(memberId, BigDecimal.ZERO);

            assertEquals(List.of(), service.getBlockers(memberId).getBlockers());
        });
    }

    @Test
    void getBlockers_rejectsWithdrawnMember() {
        inRollback(() -> {
            long memberId = createMember();
            createWallet(memberId, BigDecimal.ZERO);
            service.withdraw(memberId);

            BusinessException exception =
                assertThrows(BusinessException.class, () -> service.getBlockers(memberId));
            assertEquals(AuthErrorCode.OAUTH_MEMBER_WITHDRAWN, exception.getErrorCode());
        });
    }

    @Test
    void blocks_whenWalletHasBalance() {
        assertBlocked(WithdrawalBlocker.WALLET_BALANCE, fixture -> jdbcTemplate.update(
            "UPDATE wallets SET available_balance = 1 WHERE wallet_id = ?", fixture.walletId()));
    }

    @Test
    void blocks_whenMemberOwesOnASettlement() {
        assertBlocked(WithdrawalBlocker.UNPAID_SETTLEMENT, fixture -> {
            Appointment appointment = createAppointment(createMember(), "COMPLETED");
            long appointmentMemberId = joinAppointment(appointment.appointmentId(), fixture.memberId());
            long settlementId = createSettlement(appointment, appointment.hostMemberId(), "REQUESTED");
            insert("settlement_members", "settlement_member_id", Map.of(
                "settlement_id", settlementId,
                "appointment_member_id", appointmentMemberId,
                "share_amount", new BigDecimal("100"),
                "request_status", "PENDING"
            ));
        });
    }

    @Test
    void blocks_whenMemberIsStillOwedOnASettlement() {
        assertBlocked(WithdrawalBlocker.UNCOLLECTED_SETTLEMENT, fixture -> {
            Appointment appointment = createAppointment(createMember(), "COMPLETED");
            joinAppointment(appointment.appointmentId(), fixture.memberId());
            createSettlement(appointment, fixture.memberId(), "REQUESTED");
        });
    }

    @Test
    void blocks_whenDepositIsHeld() {
        assertBlocked(WithdrawalBlocker.HELD_DEPOSIT, fixture -> {
            Appointment appointment = createAppointment(createMember(), "RECRUITING");
            long appointmentMemberId = joinAppointment(appointment.appointmentId(), fixture.memberId());
            insert("deposits", "deposit_id", Map.of(
                "appointment_member_id", appointmentMemberId,
                "amount", new BigDecimal("5000"),
                "deposit_status", "HELD",
                "held_transfer_id", createTransfer(fixture.memberId()),
                "held_at", LocalDateTime.now()
            ));
        });
    }

    @Test
    void blocks_whenHostedAppointmentIsNotFinished() {
        assertBlocked(WithdrawalBlocker.HOSTED_APPOINTMENT,
            fixture -> createAppointment(fixture.memberId(), "RECRUITING"));
    }

    @Test
    void blocks_whenStripePaymentIsInProgress() {
        assertBlocked(WithdrawalBlocker.TOPUP_IN_PROGRESS,
            fixture -> createTopup(fixture.walletId(), "processing"));
    }

    @Test
    void doesNotBlock_onFinishedRelationsOrTopupAwaitingCard() {
        inRollback(() -> {
            long memberId = createMember();
            long walletId = createWallet(memberId, BigDecimal.ZERO);
            createAppointment(memberId, "COMPLETED");
            createAppointment(memberId, "CANCELLED");
            Appointment other = createAppointment(createMember(), "COMPLETED");
            long appointmentMemberId = joinAppointment(other.appointmentId(), memberId);
            insert("deposits", "deposit_id", Map.of(
                "appointment_member_id", appointmentMemberId,
                "amount", new BigDecimal("5000"),
                "deposit_status", "REFUNDED",
                "held_transfer_id", createTransfer(memberId),
                "held_at", LocalDateTime.now().minusHours(1),
                "resolved_at", LocalDateTime.now()
            ));
            createSettlement(other, memberId, "COMPLETED");
            // 카드 입력 전 충전은 막는 항목으로 보이지 않는다. 탈퇴가 Stripe에서 취소한다
            long topupId = createTopup(walletId, "requires_payment_method");

            assertEquals(List.of(), service.getBlockers(memberId).getBlockers());
            service.withdraw(memberId);
            assertEquals("WITHDRAWN", queryString(
                "SELECT member_status FROM members WHERE member_id = ?", memberId));
            assertEquals("CANCELLED", queryString(
                "SELECT topup_status FROM wallet_topups WHERE topup_id = ?", topupId));
        });
    }

    @Test
    void profileWrites_doNotReachWithdrawnMember() {
        inRollback(() -> {
            long memberId = createMember();
            createWallet(memberId, BigDecimal.ZERO);
            service.withdraw(memberId);

            // 탈퇴 전에 상태 검사를 통과한 요청이 탈퇴 뒤에 도착해도 익명화를 되돌리지 못한다
            assertEquals(0, memberMapper.updateProfile(
                memberId, "Restored name", null, null, null, null));
            assertEquals(0, memberMapper.completeOnboarding(
                memberId, "Restored name", "KR", "en", "KRW"));
            assertEquals(0, memberMapper.markAsMerchant(memberId, "Restored shop"));
            assertEquals(MemberWithdrawalTransactions.WITHDRAWN_DISPLAY_NAME, queryString(
                "SELECT display_name FROM members WHERE member_id = ?", memberId));
        });
    }

    private void assertBlocked(WithdrawalBlocker expected, Consumer<MemberFixture> openRelation) {
        inRollback(() -> {
            long memberId = createMember();
            long walletId = createWallet(memberId, BigDecimal.ZERO);
            long activeQrId = createQrCode(walletId, "ACTIVE");
            openRelation.accept(new MemberFixture(memberId, walletId));

            assertEquals(List.of(expected), service.getBlockers(memberId).getBlockers());
            BusinessException exception =
                assertThrows(BusinessException.class, () -> service.withdraw(memberId));
            assertEquals(MemberErrorCode.WITHDRAWAL_BLOCKED, exception.getErrorCode());

            // 막혔으면 아무것도 쓰지 않는다
            assertEquals("ACTIVE", queryString(
                "SELECT member_status FROM members WHERE member_id = ?", memberId));
            assertEquals("ACTIVE", queryString(
                "SELECT wallet_status FROM wallets WHERE wallet_id = ?", walletId));
            assertEquals("ACTIVE", qrStatus(activeQrId));
        });
    }

    private static void inRollback(Runnable body) {
        transactionTemplate.executeWithoutResult(status -> {
            status.setRollbackOnly();
            body.run();
        });
    }

    private static long createMember() {
        return insert("members", "member_id", Map.of(
            "display_name", "withdrawal-it",
            "preferred_language", "en",
            "member_status", "ACTIVE",
            "profile_image_url", "https://example.com/avatar.png",
            "nationality_code", "KR"
        ));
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

    private static long createQrCode(long walletId, String status) {
        return insert("qr_payment_codes", "qr_payment_code_id", Map.of(
            "payee_wallet_id", walletId,
            "qr_token", "withdrawal-it-" + UUID.randomUUID(),
            "amount", new BigDecimal("1000"),
            "payment_status", status,
            "expires_at", LocalDateTime.now().plusMinutes(5)
        ));
    }

    private static long createCompletedQrCode(long walletId, long memberId) {
        long qrId = createQrCode(walletId, "EXPIRED");
        jdbcTemplate.update(
            "UPDATE qr_payment_codes SET payment_status = 'COMPLETED', completed_transfer_id = ?,"
                + " completed_at = NOW() WHERE qr_payment_code_id = ?",
            createTransfer(memberId), qrId
        );
        return qrId;
    }

    private static long createTopup(long walletId, String providerStatus) {
        return insert("wallet_topups", "topup_id", Map.of(
            "wallet_id", walletId,
            "source_currency_code", "KRW",
            "topup_status", "QUOTED",
            "source_amount", new BigDecimal("10000"),
            "exchange_rate_krw_per_unit", BigDecimal.ONE,
            "krw_amount", new BigDecimal("10000"),
            "quoted_at", LocalDateTime.now(),
            "provider", "stripe",
            "provider_payment_id", "pi_withdrawal_it_" + UUID.randomUUID(),
            "provider_status", providerStatus
        ));
    }

    private static Appointment createAppointment(long hostMemberId, String status) {
        long itemId = insert("explore_items", "item_id", Map.of(
            "created_by", hostMemberId,
            "reviewed_by", hostMemberId,
            "item_type", "PLACE",
            "approval_status", "APPROVED",
            "visibility_status", "VISIBLE",
            "reviewed_at", LocalDateTime.now()
        ));
        long appointmentId = insert("appointments", "appointment_id", Map.of(
            "item_id", itemId,
            "host_member_id", hostMemberId,
            "language_code", "en",
            "appointment_name", "withdrawal-it",
            "max_members", 4,
            "deposit_amount", new BigDecimal("5000"),
            "appointment_status", status,
            "activity_start_at", LocalDateTime.now().plusDays(1),
            "activity_end_at", LocalDateTime.now().plusDays(1).plusHours(2)
        ));
        return new Appointment(appointmentId, hostMemberId);
    }

    private static long joinAppointment(long appointmentId, long memberId) {
        return insert("appointment_members", "appointment_member_id", Map.of(
            "appointment_id", appointmentId,
            "member_id", memberId,
            "membership_status", "ACTIVE"
        ));
    }

    private static long createSettlement(Appointment appointment, long payerMemberId, String status) {
        long transferId = createTransfer(payerMemberId);
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("appointment_id", appointment.appointmentId());
        values.put("created_by_member_id", payerMemberId);
        values.put("payer_member_id", payerMemberId);
        values.put("source_transfer_id", transferId);
        values.put("idempotency_key", "withdrawal-it-" + UUID.randomUUID());
        values.put("request_fingerprint", "a".repeat(64));
        values.put("settlement_status", status);
        values.put("split_method", "EQUAL");
        values.put("total_amount", new BigDecimal("200"));
        values.put("payer_share_amount", new BigDecimal("100"));
        values.put("receivable_amount", new BigDecimal("100"));
        return insert("settlements", "settlement_id", values);
    }

    private static long createTransfer(long initiatorMemberId) {
        return insert("wallet_transfers", "transfer_id", Map.of(
            "currency_code", "KRW",
            "initiator_member_id", initiatorMemberId,
            "transfer_number", "withdrawal-it-" + UUID.randomUUID(),
            "transfer_type", "QR_PAYMENT",
            "transfer_status", "COMPLETED",
            "amount", new BigDecimal("200"),
            "completed_at", LocalDateTime.now()
        ));
    }

    private static String qrStatus(long qrPaymentCodeId) {
        return queryString(
            "SELECT payment_status FROM qr_payment_codes WHERE qr_payment_code_id = ?",
            qrPaymentCodeId
        );
    }

    private static String queryString(String sql, Object... arguments) {
        return jdbcTemplate.queryForObject(sql, String.class, arguments);
    }

    private static int count(String sql, Object... arguments) {
        return jdbcTemplate.queryForObject(sql, Integer.class, arguments);
    }

    private static long insert(String table, String keyColumn, Map<String, ?> values) {
        return new SimpleJdbcInsert(dataSource)
            .withTableName(table)
            .usingColumns(values.keySet().toArray(String[]::new))
            .usingGeneratedKeyColumns(keyColumn)
            .executeAndReturnKey(values)
            .longValue();
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is required for MySQL integration tests");
        }
        return value;
    }

    private record MemberFixture(long memberId, long walletId) {
    }

    private record Appointment(long appointmentId, long hostMemberId) {
    }
}
