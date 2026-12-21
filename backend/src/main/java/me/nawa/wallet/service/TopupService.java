package me.nawa.wallet.service;

import me.nawa.wallet.dto.request.StripeIntentCreateRequest;
import me.nawa.wallet.dto.request.TopupPreviewRequest;
import me.nawa.wallet.dto.response.StripeIntentResponse;
import me.nawa.wallet.dto.response.StripeTopupStatusResponse;
import me.nawa.wallet.dto.response.StripeWebhookResponse;
import me.nawa.wallet.dto.response.TopupListResponse;
import me.nawa.wallet.dto.response.TopupMethodsResponse;
import me.nawa.wallet.dto.response.TopupPreviewResponse;

public interface TopupService {

    TopupMethodsResponse getAvailableTopupMethods();

    TopupPreviewResponse previewTopup(Long memberId, TopupPreviewRequest request);

    TopupListResponse getTopups(Long memberId, Long cursor, Integer size);

    StripeIntentResponse createStripeIntent(long memberId, String idempotencyKdy, StripeIntentCreateRequest request);

    StripeTopupStatusResponse getStripeTopupStatus(long memberId, Long topupId);

    StripeWebhookResponse applyStripeWebhookEvent(String payload, String signatureHeader);

    /**
     * 회원 탈퇴(#256)가 지갑을 닫기 전에 회원의 아직 결제할 수 있는 충전(QUOTED·FAILED)을 Stripe에서 취소한다.
     * Stripe는 결제에 실패한 PaymentIntent를 같은 client secret으로 다시 결제할 수 있게 두므로 FAILED도 포함한다.
     * 이미 결제된 충전은 취소되지 않고, 그 최신 상태를 반영해 지갑에 적립한다.
     */
    void cancelPayableTopups(long memberId);
}
