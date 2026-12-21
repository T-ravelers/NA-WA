package me.nawa.member.service;

import java.util.List;
import lombok.RequiredArgsConstructor;
import me.nawa.common.exception.BusinessException;
import me.nawa.member.domain.WithdrawalBlocker;
import me.nawa.member.dto.WithdrawalBlockersResponse;
import me.nawa.member.exception.MemberErrorCode;
import me.nawa.member.mapper.MemberWithdrawalMapper;
import me.nawa.wallet.domain.Wallet;
import me.nawa.wallet.mapper.WalletMapper;
import me.nawa.wallet.service.TopupService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 회원 탈퇴(#256). 개인정보는 지우고 돈의 흔적은 남긴다(#169).
 *
 * <p>탈퇴는 Stripe 충전 취소 하나와 트랜잭션 두 개로 나뉜다. 트랜잭션을 나눈 이유와 잠금 순서는
 * {@link MemberWithdrawalTransactions}에 있다.
 */
@Service
@RequiredArgsConstructor
public class MemberWithdrawalServiceImpl implements MemberWithdrawalService {

    private final MemberWithdrawalMapper memberWithdrawalMapper;
    private final WalletMapper walletMapper;
    private final MemberWithdrawalTransactions transactions;
    private final TopupService topupService;

    @Override
    @Transactional(readOnly = true)
    public WithdrawalBlockersResponse getBlockers(long memberId) {
        MemberWithdrawalTransactions.requireActive(memberWithdrawalMapper.findMemberStatus(memberId));
        return new WithdrawalBlockersResponse(visibleBlockers(memberId));
    }

    /**
     * 여기에 {@code @Transactional}을 붙이면 두 단계가 한 트랜잭션으로 합쳐져 교착이 되살아난다.
     * {@code MemberWithdrawalServiceImplTest}가 이를 막는다.
     */
    @Override
    public void withdraw(long memberId) {
        String status = memberWithdrawalMapper.findMemberStatus(memberId);
        if ("WITHDRAWN".equals(status)) {
            return;
        }
        MemberWithdrawalTransactions.requireActive(status);

        // 어차피 막힐 탈퇴라면 회원의 충전을 취소하지 않는다. 막는 항목의 정본 판정은 1단계가 한다.
        if (!visibleBlockers(memberId).isEmpty()) {
            throw new BusinessException(MemberErrorCode.WITHDRAWAL_BLOCKED);
        }
        topupService.cancelPayableTopups(memberId);

        if (transactions.closeWallet(memberId)) {
            transactions.eraseIdentity(memberId);
        }
    }

    /** 조회 API가 보여 주는 항목. 탈퇴가 Stripe에서 취소할 카드 입력 전 충전은 넣지 않는다. */
    private List<WithdrawalBlocker> visibleBlockers(long memberId) {
        Wallet wallet = walletMapper.findByMemberId(memberId);
        Long walletId = wallet == null ? null : wallet.getWalletId();
        return memberWithdrawalMapper.findWithdrawalCheck(memberId, walletId, false).blockers();
    }
}
