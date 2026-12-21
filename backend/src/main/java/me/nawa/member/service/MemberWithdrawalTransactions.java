package me.nawa.member.service;

import lombok.RequiredArgsConstructor;
import me.nawa.auth.exception.AuthErrorCode;
import me.nawa.common.exception.BusinessException;
import me.nawa.member.exception.MemberErrorCode;
import me.nawa.member.mapper.MemberWithdrawalMapper;
import me.nawa.wallet.domain.Wallet;
import me.nawa.wallet.mapper.WalletMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 회원 탈퇴(#256)의 두 트랜잭션. {@link MemberWithdrawalServiceImpl#withdraw}가 차례로 부른다.
 *
 * <p>둘로 나눈 이유는 교착이다. 돈이 지갑을 거치는 경로는 회원 행을 공유 잠금으로 잡는데, 지급·QR
 * 결제는 지갑을 잠근 <em>뒤</em>(거래 INSERT의 외래키 검사), 약속 참여는 지갑을 잠그기
 * <em>전</em>(참가 행 INSERT의 외래키 검사)에 잡는다. 한 트랜잭션이 회원 행과 지갑을 모두 배타
 * 잠금으로 쥐면 어느 순서로 잡아도 둘 중 하나와 교착이 난다
 * ({@code MemberWithdrawalDeadlockIntegrationTest}). 그래서 지갑을 닫는 트랜잭션은 회원 행을 잠그지
 * 않고, 회원 행을 바꾸는 트랜잭션은 지갑을 잠그지 않는다.
 */
@Service
@RequiredArgsConstructor
public class MemberWithdrawalTransactions {

    /** 탈퇴한 회원이 다른 회원의 정산·후기·거래 화면에 남을 때 보이는 이름이다. 서비스 기본 언어인 영어로 둔다. */
    static final String WITHDRAWN_DISPLAY_NAME = "Former member";

    private final MemberWithdrawalMapper memberWithdrawalMapper;
    private final WalletMapper walletMapper;

    /**
     * 1단계: 막는 항목을 판정하고 지갑을 닫는다. 닫힌 지갑이 돈이 더 움직이지 못하게 막는 관문이다.
     *
     * <p>잠금은 가맹점 QR → 지갑 순서로, QR 결제와 같은 순서다. 막는 항목은 잠그지 않고 읽는다.
     * 정산·약속 행을 잠그면 그 행을 먼저 잡고 지갑을 기다리는 지급·참여와 교착이 난다. 지갑을 쥔
     * 뒤의 조회가 그사이 커밋된 지급·참여를 보도록 READ COMMITTED로 둔다. 판정하기 전에는 아무것도
     * 쓰지 않는다. 아직 결제할 수 있는 충전(QUOTED·FAILED)은 하나라도 남으면 막는다. 바로 앞에서 Stripe 취소를
     * 거쳤으므로 남은 충전은 이미 결제가 진행 중이거나 그사이 새로 만든 것이다.
     *
     * <p>회원 행은 잠그지 않고 읽는다. 지갑이 닫혔는데 2단계가 실패하면 회원이 {@code ACTIVE}로
     * 남지만, 같은 요청을 다시 보내면 이 단계를 다시 통과해 2단계로 이어진다.
     *
     * @return 이미 탈퇴한 회원이면 {@code false}
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean closeWallet(long memberId) {
        String status = memberWithdrawalMapper.findMemberStatus(memberId);
        if ("WITHDRAWN".equals(status)) {
            return false;
        }
        requireActive(status);

        Wallet wallet = walletMapper.findByMemberId(memberId);
        Long walletId = null;
        if (wallet != null) {
            walletId = wallet.getWalletId();
            memberWithdrawalMapper.lockActiveQrCodes(walletId);
            walletMapper.findByWalletIdForUpdate(walletId);
        }

        if (!memberWithdrawalMapper.findWithdrawalCheck(memberId, walletId, true).blockers().isEmpty()) {
            throw new BusinessException(MemberErrorCode.WITHDRAWAL_BLOCKED);
        }

        if (walletId != null) {
            memberWithdrawalMapper.cancelActiveQrCodes(walletId);
            memberWithdrawalMapper.closeWallet(walletId);
        }
        return true;
    }

    /**
     * 2단계: 회원을 탈퇴 상태로 바꾸고 식별 정보를 지운다. 회원 행만 잠그고 지갑은 건드리지 않는다.
     * 같은 회원의 참여·결제가 회원 행을 쥐고 있으면 기다리는데, 그 요청은 1단계가 닫은 지갑에서
     * 실패하거나 지갑 없이 끝나므로 잠금이 곧 풀린다.
     */
    @Transactional
    public void eraseIdentity(long memberId) {
        String status = memberWithdrawalMapper.lockMemberStatus(memberId);
        if ("WITHDRAWN".equals(status)) {
            return;
        }
        requireActive(status);

        if (memberWithdrawalMapper.anonymizeAsWithdrawn(memberId, WITHDRAWN_DISPLAY_NAME) != 1) {
            throw new BusinessException(MemberErrorCode.MEMBER_NOT_FOUND);
        }
        memberWithdrawalMapper.deleteSocialAccounts(memberId);
        memberWithdrawalMapper.deletePushSubscriptions(memberId);
    }

    static void requireActive(String status) {
        if (status == null) {
            throw new BusinessException(MemberErrorCode.MEMBER_NOT_FOUND);
        }
        switch (status) {
            case "ACTIVE" -> {
            }
            case "WITHDRAWN" -> throw new BusinessException(AuthErrorCode.OAUTH_MEMBER_WITHDRAWN);
            case "SUSPENDED" -> throw new BusinessException(AuthErrorCode.OAUTH_MEMBER_SUSPENDED);
            default -> throw new BusinessException(AuthErrorCode.AUTHENTICATION_REQUIRED);
        }
    }
}
