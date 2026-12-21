package me.nawa.member.dto;

import java.util.List;
import lombok.Getter;
import me.nawa.member.domain.WithdrawalBlocker;

/** 비어 있으면 지금 탈퇴할 수 있다. */
@Getter
public class WithdrawalBlockersResponse {
    private final List<WithdrawalBlocker> blockers;

    public WithdrawalBlockersResponse(List<WithdrawalBlocker> blockers) {
        this.blockers = List.copyOf(blockers);
    }
}
