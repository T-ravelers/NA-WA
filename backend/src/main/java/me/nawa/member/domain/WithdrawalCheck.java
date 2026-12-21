package me.nawa.member.domain;

import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** {@code MemberWithdrawalMapper.findWithdrawalCheck}가 항목마다 열려 있는지를 담는다. */
@Getter
@Setter
@NoArgsConstructor
public class WithdrawalCheck {
    private boolean walletBalance;
    private boolean unpaidSettlement;
    private boolean uncollectedSettlement;
    private boolean heldDeposit;
    private boolean hostedAppointment;
    private boolean topupInProgress;

    public List<WithdrawalBlocker> blockers() {
        List<WithdrawalBlocker> blockers = new ArrayList<>();
        if (walletBalance) {
            blockers.add(WithdrawalBlocker.WALLET_BALANCE);
        }
        if (unpaidSettlement) {
            blockers.add(WithdrawalBlocker.UNPAID_SETTLEMENT);
        }
        if (uncollectedSettlement) {
            blockers.add(WithdrawalBlocker.UNCOLLECTED_SETTLEMENT);
        }
        if (heldDeposit) {
            blockers.add(WithdrawalBlocker.HELD_DEPOSIT);
        }
        if (hostedAppointment) {
            blockers.add(WithdrawalBlocker.HOSTED_APPOINTMENT);
        }
        if (topupInProgress) {
            blockers.add(WithdrawalBlocker.TOPUP_IN_PROGRESS);
        }
        return blockers;
    }
}
