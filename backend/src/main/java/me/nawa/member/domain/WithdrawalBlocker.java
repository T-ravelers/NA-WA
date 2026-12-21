package me.nawa.member.domain;

/**
 * 탈퇴를 막는 항목. 돈이나 약속으로 다른 회원과 묶인 관계가 열려 있으면 탈퇴할 수 없다(#256).
 *
 * 값 이름은 API 응답({@code GET /api/v1/members/me/withdrawal-blockers})에 그대로 나간다.
 * 프론트엔드가 이 값으로 안내 문구를 고르므로 이름을 바꾸면 화면이 깨진다.
 */
public enum WithdrawalBlocker {
    /** 지갑 잔액이 0이 아니다. 환급 경로가 없어 잔액을 남긴 채 나갈 수 없다. */
    WALLET_BALANCE,
    /** 다른 회원의 정산에서 아직 내지 않은 몫이 있다. */
    UNPAID_SETTLEMENT,
    /** 내가 요청한 정산에서 아직 받지 못한 몫이 있다. */
    UNCOLLECTED_SETTLEMENT,
    /** 약속 보증금이 예치돼 있다. 활동 전이면 약속에서 나가 환급받고, 그 뒤면 지급이 끝날 때까지 기다린다. */
    HELD_DEPOSIT,
    /** 방장인 약속이 끝나거나 취소되지 않았다. */
    HOSTED_APPOINTMENT,
    /** Stripe 결제가 진행 중인 충전이 있다. 끝나면 지갑에 돈이 들어온다. */
    TOPUP_IN_PROGRESS
}
