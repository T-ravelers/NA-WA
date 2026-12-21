package me.nawa.member.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import javax.servlet.http.Cookie;
import me.nawa.auth.cookie.AuthCookieManager;
import me.nawa.auth.security.AuthenticatedMember;
import me.nawa.auth.token.AuthTokenService;
import me.nawa.common.exception.BusinessException;
import me.nawa.common.exception.GlobalExceptionHandler;
import me.nawa.member.domain.WithdrawalBlocker;
import me.nawa.member.dto.WithdrawalBlockersResponse;
import me.nawa.member.exception.MemberErrorCode;
import me.nawa.member.service.MemberWithdrawalService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class MemberWithdrawalControllerTest {

    @Mock
    private MemberWithdrawalService memberWithdrawalService;

    @Mock
    private AuthTokenService authTokenService;

    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        AuthCookieManager authCookieManager = new AuthCookieManager(
                "access_token", "refresh_token", "oauth_state", false, "Lax", "");
        mockMvc = MockMvcBuilders
                .standaloneSetup(new MemberWithdrawalController(
                        memberWithdrawalService, authTokenService, authCookieManager))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        new AuthenticatedMember(1L), null, Collections.emptyList()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void getBlockers_returnsBlockerNamesInData() throws Exception {
        when(memberWithdrawalService.getBlockers(1L)).thenReturn(new WithdrawalBlockersResponse(
                List.of(WithdrawalBlocker.WALLET_BALANCE, WithdrawalBlocker.HELD_DEPOSIT)));

        String body = mockMvc.perform(get("/api/v1/members/me/withdrawal-blockers"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode blockers = objectMapper.readTree(body).path("data").path("blockers");
        assertEquals(2, blockers.size());
        assertEquals("WALLET_BALANCE", blockers.get(0).asText());
        assertEquals("HELD_DEPOSIT", blockers.get(1).asText());
    }

    @Test
    void withdraw_returns204_revokesRefreshToken_andClearsCookies() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(delete("/api/v1/members/me")
                        .cookie(new Cookie("refresh_token", "refresh-value")))
                .andExpect(status().isNoContent())
                .andReturn().getResponse();

        verify(memberWithdrawalService).withdraw(1L);
        verify(authTokenService).revokeRefreshToken("refresh-value");
        List<String> cookies = response.getHeaders(HttpHeaders.SET_COOKIE);
        assertTrue(cookies.stream().anyMatch(c -> c.startsWith("access_token=;") && c.contains("Max-Age=0")));
        assertTrue(cookies.stream().anyMatch(c -> c.startsWith("refresh_token=;") && c.contains("Max-Age=0")));
    }

    @Test
    void withdraw_stillSucceeds_whenRefreshRevocationFails() throws Exception {
        doThrow(new IllegalStateException("redis down"))
                .when(authTokenService).revokeRefreshToken(anyString());

        mockMvc.perform(delete("/api/v1/members/me")
                        .cookie(new Cookie("refresh_token", "refresh-value")))
                .andExpect(status().isNoContent());
    }

    @Test
    void withdraw_returns409WithoutClearingCookies_whenBlocked() throws Exception {
        doThrow(new BusinessException(MemberErrorCode.WITHDRAWAL_BLOCKED))
                .when(memberWithdrawalService).withdraw(1L);

        MockHttpServletResponse response = mockMvc.perform(delete("/api/v1/members/me")
                        .cookie(new Cookie("refresh_token", "refresh-value")))
                .andExpect(status().isConflict())
                .andReturn().getResponse();

        JsonNode body = objectMapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertEquals("MEMBER-011", body.path("error").path("code").asText());
        assertFalse(body.has("data") && !body.get("data").isNull());
        assertTrue(response.getHeaders(HttpHeaders.SET_COOKIE).isEmpty());
        verify(authTokenService, never()).revokeRefreshToken(anyString());
    }
}
