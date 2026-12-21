package me.nawa.member.service;

import java.util.List;
import lombok.RequiredArgsConstructor;
import me.nawa.auth.exception.AuthErrorCode;
import me.nawa.common.exception.BusinessException;
import me.nawa.member.domain.WithdrawalBlocker;
import me.nawa.member.dto.WithdrawalBlockersResponse;
import me.nawa.member.exception.MemberErrorCode;
import me.nawa.member.mapper.MemberWithdrawalMapper;
import me.nawa.wallet.domain.Wallet;
import me.nawa.wallet.mapper.WalletMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 회원 탈퇴(#256). 개인정보는 지우고 돈의 흔적은 남긴다(#169).
 *
 * <p>잠금 순서는 회원 행 → 가맹점 QR → 지갑이다. 막는 항목을 판정하기 전에는 아무것도 쓰지 않는다.
 * <ul>
 *   <li>지갑을 닫는 것이 관문이다. 송금·QR 결제·보증금은 지갑을 잠근 뒤 상태를 다시 보므로,
 *       탈퇴가 커밋된 뒤 도착한 돈은 닫힌 지갑에서 실패한다.</li>
 *   <li>QR 결제는 QR 행을 잠그고 지갑을 잠근다. 탈퇴도 QR을 지갑보다 먼저 잠가 같은 순서를 지킨다.</li>
 *   <li>막는 항목은 잠그지 않고 읽는다. 정산·약속 행을 잠그면 그 행을 먼저 잡고 지갑을 기다리는
 *       경로와 교착이 난다.</li>
 *   <li>READ COMMITTED로 둔다. 잠금을 얻은 뒤의 조회가 그사이 커밋된 지급·참여를 보게 하려는 것이다.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class MemberWithdrawalServiceImpl implements MemberWithdrawalService {

    /** 탈퇴한 회원이 다른 회원의 정산·후기·거래 화면에 남을 때 보이는 이름이다. 서비스 기본 언어인 영어로 둔다. */
    static final String WITHDRAWN_DISPLAY_NAME = "Former member";

    private final MemberWithdrawalMapper memberWithdrawalMapper;
    private final WalletMapper walletMapper;

    @Override
    @Transactional(readOnly = true)
    public WithdrawalBlockersResponse getBlockers(long memberId) {
        requireActive(memberWithdrawalMapper.findMemberStatus(memberId));
        Wallet wallet = walletMapper.findByMemberId(memberId);
        Long walletId = wallet == null ? null : wallet.getWalletId();
        return new WithdrawalBlockersResponse(
                memberWithdrawalMapper.findWithdrawalCheck(memberId, walletId).blockers()
        );
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void withdraw(long memberId) {
        String status = memberWithdrawalMapper.lockMemberStatus(memberId);
        if ("WITHDRAWN".equals(status)) {
            return;
        }
        requireActive(status);

        Wallet wallet = walletMapper.findByMemberId(memberId);
        Long walletId = null;
        if (wallet != null) {
            walletId = wallet.getWalletId();
            memberWithdrawalMapper.lockActiveQrCodes(walletId);
            walletMapper.findByWalletIdForUpdate(walletId);
        }

        List<WithdrawalBlocker> blockers =
                memberWithdrawalMapper.findWithdrawalCheck(memberId, walletId).blockers();
        if (!blockers.isEmpty()) {
            throw new BusinessException(MemberErrorCode.WITHDRAWAL_BLOCKED);
        }

        if (walletId != null) {
            memberWithdrawalMapper.cancelActiveQrCodes(walletId);
            memberWithdrawalMapper.closeWallet(walletId);
        }
        if (memberWithdrawalMapper.anonymizeAsWithdrawn(memberId, WITHDRAWN_DISPLAY_NAME) != 1) {
            throw new BusinessException(MemberErrorCode.MEMBER_NOT_FOUND);
        }
        memberWithdrawalMapper.deleteSocialAccounts(memberId);
        memberWithdrawalMapper.deletePushSubscriptions(memberId);
    }

    private static void requireActive(String status) {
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
