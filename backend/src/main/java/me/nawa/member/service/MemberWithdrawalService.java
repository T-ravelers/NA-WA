package me.nawa.member.service;

import me.nawa.member.dto.WithdrawalBlockersResponse;

public interface MemberWithdrawalService {

    WithdrawalBlockersResponse getBlockers(long memberId);

    /**
     * 막는 항목이 없으면 회원을 탈퇴시킨다. 이미 탈퇴한 회원이면 아무것도 바꾸지 않는다.
     * 막는 항목이 있으면 {@code MEMBER-011}로 실패한다.
     */
    void withdraw(long memberId);
}
