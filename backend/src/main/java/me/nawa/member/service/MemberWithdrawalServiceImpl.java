package me.nawa.member.service;

import lombok.RequiredArgsConstructor;
import me.nawa.member.dto.WithdrawalBlockersResponse;
import me.nawa.member.mapper.MemberWithdrawalMapper;
import me.nawa.wallet.domain.Wallet;
import me.nawa.wallet.mapper.WalletMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 회원 탈퇴(#256). 개인정보는 지우고 돈의 흔적은 남긴다(#169).
 *
 * <p>탈퇴는 트랜잭션 두 개로 나뉜다. 이유와 잠금 순서는 {@link MemberWithdrawalTransactions}에 있다.
 */
@Service
@RequiredArgsConstructor
public class MemberWithdrawalServiceImpl implements MemberWithdrawalService {

    private final MemberWithdrawalMapper memberWithdrawalMapper;
    private final WalletMapper walletMapper;
    private final MemberWithdrawalTransactions transactions;

    @Override
    @Transactional(readOnly = true)
    public WithdrawalBlockersResponse getBlockers(long memberId) {
        MemberWithdrawalTransactions.requireActive(memberWithdrawalMapper.findMemberStatus(memberId));
        Wallet wallet = walletMapper.findByMemberId(memberId);
        Long walletId = wallet == null ? null : wallet.getWalletId();
        return new WithdrawalBlockersResponse(
                memberWithdrawalMapper.findWithdrawalCheck(memberId, walletId).blockers()
        );
    }

    /**
     * 여기에 {@code @Transactional}을 붙이면 두 단계가 한 트랜잭션으로 합쳐져 교착이 되살아난다.
     * {@code MemberWithdrawalServiceImplTest}가 이를 막는다.
     */
    @Override
    public void withdraw(long memberId) {
        if (transactions.closeWallet(memberId)) {
            transactions.eraseIdentity(memberId);
        }
    }
}
