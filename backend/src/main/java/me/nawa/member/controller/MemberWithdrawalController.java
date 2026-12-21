package me.nawa.member.controller;

import javax.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;
import me.nawa.auth.cookie.AuthCookieManager;
import me.nawa.auth.security.AuthenticatedMember;
import me.nawa.auth.token.AuthTokenService;
import me.nawa.common.response.ApiResponse;
import me.nawa.member.dto.WithdrawalBlockersResponse;
import me.nawa.member.service.MemberWithdrawalService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/members/me")
@RequiredArgsConstructor
@Log4j2
public class MemberWithdrawalController {

    private final MemberWithdrawalService memberWithdrawalService;
    private final AuthTokenService authTokenService;
    private final AuthCookieManager authCookieManager;

    @GetMapping("/withdrawal-blockers")
    public ApiResponse<WithdrawalBlockersResponse> getWithdrawalBlockers(
            @AuthenticationPrincipal AuthenticatedMember member) {
        return ApiResponse.success(
                memberWithdrawalService.getBlockers(member.getMemberId())
        );
    }

    /**
     * 탈퇴가 커밋된 뒤 로그아웃과 같은 방식으로 쿠키를 지운다. 이 요청의 refresh 세션은 바로 지우고,
     * 다른 기기의 세션은 다음 refresh 때 회원 상태 검사에서 지워진다. 이미 발급된 access 토큰은
     * 만료(15분)까지 남지만, 돈이 움직이는 경로는 닫힌 지갑에서 실패한다.
     */
    @DeleteMapping
    public ResponseEntity<Void> withdraw(
            @AuthenticationPrincipal AuthenticatedMember member,
            HttpServletRequest request) {
        memberWithdrawalService.withdraw(member.getMemberId());

        authCookieManager.findRefreshToken(request.getCookies())
                .ifPresent(refreshToken -> {
                    try {
                        authTokenService.revokeRefreshToken(refreshToken);
                    } catch (RuntimeException exception) {
                        log.error(
                                "[WithdrawalRefreshRevocationFailure] type={}",
                                exception.getClass().getName(),
                                exception
                        );
                    }
                });

        return ResponseEntity.noContent()
                .header(
                        HttpHeaders.SET_COOKIE,
                        authCookieManager.deleteAccessTokenCookie().toString(),
                        authCookieManager.deleteRefreshTokenCookie().toString()
                )
                .build();
    }
}
