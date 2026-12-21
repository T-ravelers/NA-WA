package me.nawa.journey.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import me.nawa.appointment.exception.AppointmentErrorCode;
import me.nawa.appointment.service.AppointmentService;
import me.nawa.common.exception.BusinessException;
import me.nawa.common.exception.CommonErrorCode;
import me.nawa.journey.domain.Journey;
import me.nawa.journey.domain.JourneyExploreItem;
import me.nawa.journey.domain.JourneyItem;
import me.nawa.journey.domain.JourneyTimelineItem;
import me.nawa.journey.domain.TripRegion;
import me.nawa.journey.dto.request.JourneyCreateRequest;
import me.nawa.journey.dto.request.JourneyItemCreateRequest;
import me.nawa.journey.dto.request.JourneyRegionRequest;
import me.nawa.journey.dto.request.JourneyUpdateRequest;
import me.nawa.journey.dto.response.JourneyDetailResponse;
import me.nawa.journey.dto.response.JourneyItemExistsResponse;
import me.nawa.journey.dto.response.JourneyItemResponse;
import me.nawa.journey.dto.response.JourneyResponse;
import me.nawa.journey.dto.response.JourneyTimelineResponse;
import me.nawa.journey.dto.response.JourneySummaryResponse;
import me.nawa.journey.exception.JourneyErrorCode;
import me.nawa.journey.mapper.JourneyMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.dao.DuplicateKeyException;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class JourneyServiceTest {

    @Mock
    private JourneyMapper journeyMapper;

    @Mock
    private AppointmentService appointmentService;

    @InjectMocks
    private JourneyService journeyService;

    @Test
    void createJourney_allowsEmptyRegions() {
        JourneyCreateRequest request = validRequest();
        request.setRegions(null);

        doAnswer(invocation -> {
            Journey journey = invocation.getArgument(0);
            journey.setTripId(10L);
            return null;
        }).when(journeyMapper).insertJourney(any(Journey.class));

        JourneyResponse result = journeyService.createJourney(1L, request);

        assertEquals(10L, result.getTripId());
        assertEquals("Seoul Foodie Week", result.getTitle());
        assertEquals(BigDecimal.valueOf(1000), result.getBudgetAmount());
        assertEquals(List.of(), result.getRegions());
        verify(journeyMapper, never()).insertRegions(anyList());
    }

    @Test
    void updateJourney_replacesSettingsAndRegions() {
        JourneyUpdateRequest request = validUpdateRequest();
        request.setTitle(" Updated Seoul Journey ");
        request.setCompanionPreference("  FRIENDS  ");
        request.setRegions(List.of(
            new JourneyRegionRequest("BUSAN", " Busan ", 1),
            new JourneyRegionRequest(" SEOUL ", " Seoul ", 0)
        ));
        Journey journey = ownedJourney(20L);
        when(journeyMapper.findJourneyByIdForUpdate(20L)).thenReturn(journey);
        when(journeyMapper.hasJourneyItemsOutsideRange(
            20L,
            request.getStartDate(),
            request.getEndDate()
        )).thenReturn(false);
        when(journeyMapper.updateJourney(any(Journey.class))).thenReturn(1);

        JourneyResponse result = journeyService.updateJourney(1L, 20L, request);

        org.mockito.ArgumentCaptor<Journey> journeyCaptor =
            org.mockito.ArgumentCaptor.forClass(Journey.class);
        verify(journeyMapper).updateJourney(journeyCaptor.capture());
        assertEquals(
            "Updated Seoul Journey",
            journeyCaptor.getValue().getTitle()
        );
        assertEquals(
            "FRIENDS",
            journeyCaptor.getValue().getCompanionPreference()
        );
        verify(journeyMapper).softDeleteRegionsByTripId(20L);

        org.mockito.ArgumentCaptor<List<TripRegion>> regionsCaptor =
            org.mockito.ArgumentCaptor.forClass(List.class);
        verify(journeyMapper).insertRegions(regionsCaptor.capture());
        assertEquals("SEOUL", regionsCaptor.getValue().get(0).getRegionCode());
        assertEquals("Seoul", regionsCaptor.getValue().get(0).getRegionName());
        assertEquals("Updated Seoul Journey", result.getTitle());
        assertEquals(2, result.getRegions().size());
    }

    @Test
    void updateJourney_allowsEmptyRegionsAndClearsExistingRegions() {
        JourneyUpdateRequest request = validUpdateRequest();
        Journey journey = ownedJourney(21L);
        when(journeyMapper.findJourneyByIdForUpdate(21L)).thenReturn(journey);
        when(journeyMapper.hasJourneyItemsOutsideRange(
            21L,
            request.getStartDate(),
            request.getEndDate()
        )).thenReturn(false);
        when(journeyMapper.updateJourney(any(Journey.class))).thenReturn(1);

        JourneyResponse result = journeyService.updateJourney(1L, 21L, request);

        verify(journeyMapper).softDeleteRegionsByTripId(21L);
        verify(journeyMapper, never()).insertRegions(anyList());
        assertEquals(List.of(), result.getRegions());
    }

    @Test
    void updateJourney_throwsConflictWhenItemsFallOutsideNewRange() {
        JourneyUpdateRequest request = validUpdateRequest();
        when(journeyMapper.findJourneyByIdForUpdate(22L)).thenReturn(
            ownedJourney(22L)
        );
        when(journeyMapper.hasJourneyItemsOutsideRange(
            22L,
            request.getStartDate(),
            request.getEndDate()
        )).thenReturn(true);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.updateJourney(1L, 22L, request)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_DATE_RANGE_CONFLICT,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).updateJourney(any(Journey.class));
        verify(journeyMapper, never()).softDeleteRegionsByTripId(22L);
    }

    @Test
    void updateJourney_throwsInvalidInputWhenRegionsAreOmitted() {
        JourneyUpdateRequest request = validUpdateRequest();
        request.setRegions(null);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.updateJourney(1L, 23L, request)
        );

        assertEquals(
            JourneyErrorCode.INVALID_JOURNEY_INPUT,
            exception.getErrorCode()
        );
        verifyNoInteractions(journeyMapper);
    }

    @Test
    void updateJourney_throwsForbiddenWhenJourneyHasDifferentOwner() {
        JourneyUpdateRequest request = validUpdateRequest();
        Journey journey = ownedJourney(24L);
        journey.setMemberId(2L);
        when(journeyMapper.findJourneyByIdForUpdate(24L)).thenReturn(journey);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.updateJourney(1L, 24L, request)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_FORBIDDEN,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).hasJourneyItemsOutsideRange(
            any(), any(), any()
        );
    }

    @Test
    void updateJourney_throwsNotFoundWhenJourneyDoesNotExist() {
        JourneyUpdateRequest request = validUpdateRequest();
        when(journeyMapper.findJourneyByIdForUpdate(25L)).thenReturn(null);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.updateJourney(1L, 25L, request)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_NOT_FOUND,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).hasJourneyItemsOutsideRange(
            any(), any(), any()
        );
    }

    @Test
    void updateJourney_throwsInternalErrorWhenUpdateAffectsNoRow() {
        JourneyUpdateRequest request = validUpdateRequest();
        when(journeyMapper.findJourneyByIdForUpdate(26L)).thenReturn(
            ownedJourney(26L)
        );
        when(journeyMapper.hasJourneyItemsOutsideRange(
            26L,
            request.getStartDate(),
            request.getEndDate()
        )).thenReturn(false);
        when(journeyMapper.updateJourney(any(Journey.class))).thenReturn(0);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.updateJourney(1L, 26L, request)
        );

        assertEquals(
            CommonErrorCode.INTERNAL_SERVER_ERROR,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).softDeleteRegionsByTripId(26L);
    }

    @Test
    void createJourney_locksMemberAndChecksOverlapBeforeInsert() {
        JourneyCreateRequest request = validRequest();

        journeyService.createJourney(1L, request);

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(journeyMapper);
        order.verify(journeyMapper).findMemberIdForUpdate(1L);
        order.verify(journeyMapper).existsOverlappingJourney(
            1L,
            request.getStartDate(),
            request.getEndDate(),
            null
        );
        order.verify(journeyMapper).insertJourney(any(Journey.class));
    }

    @Test
    void createJourney_rejectsPeriodOverlappingAnotherJourney() {
        JourneyCreateRequest request = validRequest();
        when(journeyMapper.existsOverlappingJourney(
            1L,
            request.getStartDate(),
            request.getEndDate(),
            null
        )).thenReturn(true);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.createJourney(1L, request)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_DATE_OVERLAP,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).insertJourney(any(Journey.class));
        verify(journeyMapper, never()).insertRegions(anyList());
    }

    @Test
    void updateJourney_skipsOverlapCheck_whenPeriodIsUnchanged() {
        // 규칙 전에 겹쳐 저장된 여정도 제목·예산은 고칠 수 있어야 한다.
        JourneyUpdateRequest request = validUpdateRequest();
        when(journeyMapper.findJourneyByIdForUpdate(27L)).thenReturn(
            ownedJourney(27L)
        );
        when(journeyMapper.updateJourney(any(Journey.class))).thenReturn(1);

        journeyService.updateJourney(1L, 27L, request);

        verify(journeyMapper, never()).findMemberIdForUpdate(any());
        verify(journeyMapper, never()).existsOverlappingJourney(
            any(), any(), any(), any()
        );
        verify(journeyMapper).updateJourney(any(Journey.class));
    }

    @Test
    void updateJourney_rejectsChangedPeriodOverlappingAnotherJourney() {
        JourneyUpdateRequest request = validUpdateRequest();
        request.setEndDate(LocalDate.of(2026, 4, 5));
        when(journeyMapper.findJourneyByIdForUpdate(28L)).thenReturn(
            ownedJourney(28L)
        );
        when(journeyMapper.existsOverlappingJourney(
            1L,
            request.getStartDate(),
            request.getEndDate(),
            28L
        )).thenReturn(true);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.updateJourney(1L, 28L, request)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_DATE_OVERLAP,
            exception.getErrorCode()
        );
        // 겹침(JOURNEY-013)이 기간 밖 일정(JOURNEY-009)보다 먼저다.
        verify(journeyMapper, never()).hasJourneyItemsOutsideRange(
            any(), any(), any()
        );
        verify(journeyMapper, never()).updateJourney(any(Journey.class));
        verify(journeyMapper, never()).softDeleteRegionsByTripId(28L);
    }

    @Test
    void createAndUpdateJourney_readCommittedForOverlapCheck() throws Exception {
        // REPEATABLE READ면 잠금 앞의 조회가 스냅샷을 고정해 동시 요청의 새 여정을 못 본다.
        for (java.lang.reflect.Method method : List.of(
            JourneyService.class.getMethod(
                "createJourney", Long.class, JourneyCreateRequest.class
            ),
            JourneyService.class.getMethod(
                "updateJourney", Long.class, Long.class, JourneyUpdateRequest.class
            )
        )) {
            assertEquals(
                org.springframework.transaction.annotation.Isolation.READ_COMMITTED,
                method.getAnnotation(
                    org.springframework.transaction.annotation.Transactional.class
                ).isolation(),
                method.getName()
            );
        }
    }

    @Test
    void updateJourney_locksJourneyThenMember_whenOnlyStartDateChanges() {
        // 약속 참여와 같은 순서(여정 행 → 회원 행)여야 서로를 기다리지 않는다.
        JourneyUpdateRequest request = validUpdateRequest();
        request.setStartDate(LocalDate.of(2026, 3, 27));
        when(journeyMapper.findJourneyByIdForUpdate(29L)).thenReturn(
            ownedJourney(29L)
        );
        when(journeyMapper.hasJourneyItemsOutsideRange(
            29L,
            request.getStartDate(),
            request.getEndDate()
        )).thenReturn(false);
        when(journeyMapper.updateJourney(any(Journey.class))).thenReturn(1);

        journeyService.updateJourney(1L, 29L, request);

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(journeyMapper);
        order.verify(journeyMapper).findJourneyByIdForUpdate(29L);
        order.verify(journeyMapper).findMemberIdForUpdate(1L);
        order.verify(journeyMapper).existsOverlappingJourney(
            1L,
            request.getStartDate(),
            request.getEndDate(),
            29L
        );
        order.verify(journeyMapper).updateJourney(any(Journey.class));
    }

    @Test
    void addJourneyItem_createsAddedEventWithNullConfirmationFields() {
        JourneyItemCreateRequest request = itemRequest();
        request.setDisplayOrder(2);
        request.setNote("오전 방문");
        when(journeyMapper.findJourneyByIdForUpdate(90L)).thenReturn(
            ownedJourney(90L)
        );
        when(journeyMapper.findAvailableExploreItemById(300L)).thenReturn(
            JourneyExploreItem.builder()
                .itemId(300L)
                .itemType("EVENT")
                .build()
        );
        when(journeyMapper.existsJourneyItem(
            90L,
            300L,
            request.getVisitDate()
        )).thenReturn(false);
        doAnswer(invocation -> {
            JourneyItem item = invocation.getArgument(0);
            item.setTripItemId(901L);
            return null;
        }).when(journeyMapper).insertJourneyItem(any(JourneyItem.class));
        when(journeyMapper.findJourneyItemById(901L)).thenReturn(
            JourneyItem.builder()
                .tripItemId(901L)
                .tripId(90L)
                .itemId(300L)
                .itemType("EVENT")
                .visitDate(request.getVisitDate())
                .tripItemStatus("ADDED")
                .displayOrder(2)
                .note("오전 방문")
                .createdAt(LocalDateTime.of(2026, 4, 1, 10, 0))
                .build()
        );

        JourneyItemResponse result = journeyService.addJourneyItem(
            1L,
            90L,
            request
        );

        assertEquals(901L, result.getTripItemId());
        assertEquals(90L, result.getJourneyId());
        assertEquals("EVENT", result.getItemType());
        assertEquals("ADDED", result.getTripItemStatus());
        assertEquals(2, result.getDisplayOrder());
        assertEquals("오전 방문", result.getNote());
        assertNull(result.getAppointmentId());
        assertNull(result.getConfirmedAt());
    }

    @Test
    void addJourneyItem_defaultsDisplayOrderAndNormalizesBlankNote() {
        JourneyItemCreateRequest request = itemRequest();
        request.setDisplayOrder(null);
        request.setNote("  ");
        when(journeyMapper.findJourneyByIdForUpdate(90L)).thenReturn(
            ownedJourney(90L)
        );
        when(journeyMapper.findAvailableExploreItemById(300L)).thenReturn(
            JourneyExploreItem.builder().itemId(300L).itemType("PLACE").build()
        );
        when(journeyMapper.existsJourneyItem(
            90L,
            300L,
            request.getVisitDate()
        )).thenReturn(false);
        doAnswer(invocation -> {
            JourneyItem item = invocation.getArgument(0);
            item.setTripItemId(902L);
            return null;
        }).when(journeyMapper).insertJourneyItem(any(JourneyItem.class));
        when(journeyMapper.findJourneyItemById(902L)).thenReturn(
            JourneyItem.builder()
                .tripItemId(902L)
                .tripId(90L)
                .itemId(300L)
                .itemType("PLACE")
                .visitDate(request.getVisitDate())
                .tripItemStatus("ADDED")
                .displayOrder(0)
                .build()
        );

        journeyService.addJourneyItem(1L, 90L, request);

        org.mockito.ArgumentCaptor<JourneyItem> captor =
            org.mockito.ArgumentCaptor.forClass(JourneyItem.class);
        verify(journeyMapper).insertJourneyItem(captor.capture());
        assertEquals(0, captor.getValue().getDisplayOrder());
        assertNull(captor.getValue().getNote());
        assertEquals("ADDED", captor.getValue().getTripItemStatus());
        assertNull(captor.getValue().getAppointmentId());
        assertNull(captor.getValue().getConfirmedAt());
    }

    @Test
    void addJourneyItem_throwsInternalError_whenGeneratedKeyIsMissing() {
        JourneyItemCreateRequest request = itemRequest();
        when(journeyMapper.findJourneyByIdForUpdate(90L)).thenReturn(
            ownedJourney(90L)
        );
        when(journeyMapper.findAvailableExploreItemById(300L)).thenReturn(
            JourneyExploreItem.builder().itemId(300L).itemType("EVENT").build()
        );
        when(journeyMapper.existsJourneyItem(
            90L,
            300L,
            request.getVisitDate()
        )).thenReturn(false);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.addJourneyItem(1L, 90L, request)
        );

        assertEquals(
            CommonErrorCode.INTERNAL_SERVER_ERROR,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).findJourneyItemById(any());
    }

    @Test
    void addJourneyItem_throwsInternalError_whenCreatedItemCannotBeReloaded() {
        JourneyItemCreateRequest request = itemRequest();
        when(journeyMapper.findJourneyByIdForUpdate(90L)).thenReturn(
            ownedJourney(90L)
        );
        when(journeyMapper.findAvailableExploreItemById(300L)).thenReturn(
            JourneyExploreItem.builder().itemId(300L).itemType("EVENT").build()
        );
        when(journeyMapper.existsJourneyItem(
            90L,
            300L,
            request.getVisitDate()
        )).thenReturn(false);
        doAnswer(invocation -> {
            JourneyItem item = invocation.getArgument(0);
            item.setTripItemId(903L);
            return null;
        }).when(journeyMapper).insertJourneyItem(any(JourneyItem.class));
        when(journeyMapper.findJourneyItemById(903L)).thenReturn(null);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.addJourneyItem(1L, 90L, request)
        );

        assertEquals(
            CommonErrorCode.INTERNAL_SERVER_ERROR,
            exception.getErrorCode()
        );
    }

    @Test
    void addJourneyItem_throwsDuplicate_whenExistingItemMatchesTripDate() {
        JourneyItemCreateRequest request = itemRequest();
        when(journeyMapper.findJourneyByIdForUpdate(90L)).thenReturn(
            ownedJourney(90L)
        );
        when(journeyMapper.findAvailableExploreItemById(300L)).thenReturn(
            JourneyExploreItem.builder().itemId(300L).itemType("EVENT").build()
        );
        when(journeyMapper.existsJourneyItem(
            90L,
            300L,
            request.getVisitDate()
        )).thenReturn(true);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.addJourneyItem(1L, 90L, request)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_ITEM_DUPLICATE,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).insertJourneyItem(any(JourneyItem.class));
    }

    @Test
    void addJourneyItem_mapsConcurrentUniqueViolationToDuplicate() {
        JourneyItemCreateRequest request = itemRequest();
        when(journeyMapper.findJourneyByIdForUpdate(90L)).thenReturn(
            ownedJourney(90L)
        );
        when(journeyMapper.findAvailableExploreItemById(300L)).thenReturn(
            JourneyExploreItem.builder().itemId(300L).itemType("EVENT").build()
        );
        when(journeyMapper.existsJourneyItem(
            90L,
            300L,
            request.getVisitDate()
        )).thenReturn(false);
        org.mockito.Mockito.doThrow(new DuplicateKeyException("duplicate"))
            .when(journeyMapper).insertJourneyItem(any(JourneyItem.class));

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.addJourneyItem(1L, 90L, request)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_ITEM_DUPLICATE,
            exception.getErrorCode()
        );
    }

    @Test
    void addJourneyItem_throwsDateError_whenVisitDateIsOutsideJourney() {
        JourneyItemCreateRequest request = itemRequest();
        request.setVisitDate(LocalDate.of(2026, 4, 4));
        when(journeyMapper.findJourneyByIdForUpdate(90L)).thenReturn(
            ownedJourney(90L)
        );
        when(journeyMapper.findAvailableExploreItemById(300L)).thenReturn(
            JourneyExploreItem.builder().itemId(300L).itemType("EVENT").build()
        );

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.addJourneyItem(1L, 90L, request)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_ITEM_DATE_OUT_OF_RANGE,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).insertJourneyItem(any(JourneyItem.class));
    }

    @Test
    void addJourneyItem_throwsItemPeriodError_whenVisitDateIsBeforeEventStart() {
        JourneyItemCreateRequest request = itemRequest();
        when(journeyMapper.findJourneyByIdForUpdate(90L)).thenReturn(
            ownedJourney(90L)
        );
        when(journeyMapper.findAvailableExploreItemById(300L)).thenReturn(
            eventItem(LocalDate.of(2026, 4, 2), LocalDate.of(2026, 4, 3))
        );

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.addJourneyItem(1L, 90L, request)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_ITEM_OUTSIDE_ITEM_PERIOD,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).insertJourneyItem(any(JourneyItem.class));
    }

    @Test
    void addJourneyItem_throwsItemPeriodError_whenVisitDateIsAfterEventEnd() {
        JourneyItemCreateRequest request = itemRequest();
        when(journeyMapper.findJourneyByIdForUpdate(90L)).thenReturn(
            ownedJourney(90L)
        );
        when(journeyMapper.findAvailableExploreItemById(300L)).thenReturn(
            eventItem(LocalDate.of(2026, 3, 28), LocalDate.of(2026, 3, 30))
        );

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.addJourneyItem(1L, 90L, request)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_ITEM_OUTSIDE_ITEM_PERIOD,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).insertJourneyItem(any(JourneyItem.class));
    }

    /*
     * 상시 이벤트의 운영 기간은 [startDate, ∞)다. 상한이 없다고 해서 하한까지 없는 것이
     * 아니라는 것을 고정한다 — 여기를 열어 두면 아직 시작하지 않은 상시 이벤트가 담긴다.
     */
    @Test
    void addJourneyItem_throwsItemPeriodError_whenPermanentEventHasNotStarted() {
        JourneyItemCreateRequest request = itemRequest();
        when(journeyMapper.findJourneyByIdForUpdate(90L)).thenReturn(
            ownedJourney(90L)
        );
        when(journeyMapper.findAvailableExploreItemById(300L)).thenReturn(
            eventItem(LocalDate.of(2026, 4, 2), null)
        );

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.addJourneyItem(1L, 90L, request)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_ITEM_OUTSIDE_ITEM_PERIOD,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).insertJourneyItem(any(JourneyItem.class));
    }

    @Test
    void addJourneyItem_allowsPermanentEvent_whenVisitDateIsAfterStart() {
        JourneyItemCreateRequest request = itemRequest();
        stubSuccessfulItemInsert(
            request,
            eventItem(LocalDate.of(2026, 3, 28), null),
            "EVENT"
        );

        JourneyItemResponse result = journeyService.addJourneyItem(
            1L,
            90L,
            request
        );

        assertEquals(901L, result.getTripItemId());
    }

    /*
     * place 테이블에는 운영 기간 컬럼이 없어 PLACE 행은 LEFT JOIN 때문에 기간이 비어
     * 온다. 없는 근거로 거절하면 사용자가 고칠 방법이 없으므로 그냥 통과해야 한다.
     */
    @Test
    void addJourneyItem_skipsItemPeriodCheck_whenItemIsPlace() {
        JourneyItemCreateRequest request = itemRequest();
        // 방문 날짜(2026-04-01) 밖의 기간을 일부러 채운다. 비워 두면 기간 검사가 그냥
        // 지나가므로, itemType 분기를 지우더라도 이 테스트가 통과해 버린다.
        stubSuccessfulItemInsert(
            request,
            JourneyExploreItem.builder()
                .itemId(300L)
                .itemType("PLACE")
                .startDate(LocalDate.of(2026, 4, 2))
                .endDate(LocalDate.of(2026, 4, 3))
                .build(),
            "PLACE"
        );

        JourneyItemResponse result = journeyService.addJourneyItem(
            1L,
            90L,
            request
        );

        assertEquals("PLACE", result.getItemType());
    }

    @Test
    void addJourneyItem_throwsDisplayOrderError_whenNegative() {
        JourneyItemCreateRequest request = itemRequest();
        request.setDisplayOrder(-1);
        when(journeyMapper.findJourneyByIdForUpdate(90L)).thenReturn(
            ownedJourney(90L)
        );

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.addJourneyItem(1L, 90L, request)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_ITEM_DISPLAY_ORDER_INVALID,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).findAvailableExploreItemById(300L);
    }

    @Test
    void addJourneyItem_throwsNotFound_whenExploreItemIsUnavailable() {
        JourneyItemCreateRequest request = itemRequest();
        when(journeyMapper.findJourneyByIdForUpdate(90L)).thenReturn(
            ownedJourney(90L)
        );
        when(journeyMapper.findAvailableExploreItemById(300L)).thenReturn(null);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.addJourneyItem(1L, 90L, request)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_ITEM_NOT_FOUND,
            exception.getErrorCode()
        );
    }

    @Test
    void addJourneyItem_throwsTypeError_whenExploreItemTypeIsUnsupported() {
        JourneyItemCreateRequest request = itemRequest();
        when(journeyMapper.findJourneyByIdForUpdate(90L)).thenReturn(
            ownedJourney(90L)
        );
        when(journeyMapper.findAvailableExploreItemById(300L)).thenReturn(
            JourneyExploreItem.builder().itemId(300L).itemType("HOTEL").build()
        );

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.addJourneyItem(1L, 90L, request)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_ITEM_TYPE_UNSUPPORTED,
            exception.getErrorCode()
        );
    }

    @Test
    void addJourneyItem_throwsForbidden_whenJourneyHasDifferentOwner() {
        JourneyItemCreateRequest request = itemRequest();
        Journey journey = ownedJourney(90L);
        journey.setMemberId(2L);
        when(journeyMapper.findJourneyByIdForUpdate(90L)).thenReturn(journey);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.addJourneyItem(1L, 90L, request)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_FORBIDDEN,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).findAvailableExploreItemById(300L);
    }

    @Test
    void deleteJourneyItem_softDeletesAddedItem() {
        when(journeyMapper.findJourneyByIdForUpdate(30L)).thenReturn(
            ownedJourney(30L)
        );
        when(journeyMapper.findJourneyItemForUpdate(30L, 301L, 1L)).thenReturn(
            journeyItem(301L, "ADDED", null, null)
        );
        when(journeyMapper.softDeleteJourneyItem(30L, 301L)).thenReturn(1);

        journeyService.deleteJourneyItem(1L, 30L, 301L);

        verify(journeyMapper).softDeleteJourneyItem(30L, 301L);
        verifyNoInteractions(appointmentService);
    }

    @Test
    void deleteJourneyItem_cancelsNonHostBeforeConfirmedItemDeletion() {
        when(journeyMapper.findJourneyByIdForUpdate(31L)).thenReturn(
            ownedJourney(31L)
        );
        when(journeyMapper.findJourneyItemForUpdate(31L, 311L, 1L)).thenReturn(
            journeyItem(311L, "CONFIRMED", 900L, 2L)
        );
        when(journeyMapper.softDeleteJourneyItem(31L, 311L)).thenReturn(1);

        journeyService.deleteJourneyItem(1L, 31L, 311L);

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(
            appointmentService,
            journeyMapper
        );
        order.verify(appointmentService).leaveAppointment(1L, 900L);
        order.verify(journeyMapper).softDeleteJourneyItem(31L, 311L);
    }

    @Test
    void deleteJourneyItem_rejectsAppointmentHost() {
        when(journeyMapper.findJourneyByIdForUpdate(32L)).thenReturn(
            ownedJourney(32L)
        );
        when(journeyMapper.findJourneyItemForUpdate(32L, 321L, 1L)).thenReturn(
            journeyItem(321L, "CONFIRMED", 901L, 1L)
        );

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.deleteJourneyItem(1L, 32L, 321L)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_APPOINTMENT_HOST_DELETE_CONFLICT,
            exception.getErrorCode()
        );
        verifyNoInteractions(appointmentService);
        verify(journeyMapper, never()).softDeleteJourneyItem(any(), any());
    }

    @Test
    void deleteJourneyItem_deletesFormerHostAfterAppointmentLeave() {
        when(journeyMapper.findJourneyByIdForUpdate(33L)).thenReturn(
            ownedJourney(33L)
        );
        JourneyItem item = journeyItem(331L, "CONFIRMED", 902L, 2L);
        item.setAppointmentMembershipStatus("LEFT");
        when(journeyMapper.findJourneyItemForUpdate(33L, 331L, 1L))
            .thenReturn(item);
        when(journeyMapper.softDeleteJourneyItem(33L, 331L)).thenReturn(1);

        journeyService.deleteJourneyItem(1L, 33L, 331L);

        verifyNoInteractions(appointmentService);
        verify(journeyMapper).softDeleteJourneyItem(33L, 331L);
    }

    @Test
    void deleteJourneyItem_keepsItemWhenCancellationFails() {
        when(journeyMapper.findJourneyByIdForUpdate(33L)).thenReturn(
            ownedJourney(33L)
        );
        when(journeyMapper.findJourneyItemForUpdate(33L, 332L, 1L)).thenReturn(
            journeyItem(332L, "CONFIRMED", 902L, 2L)
        );
        doThrow(new BusinessException(
            AppointmentErrorCode.CANCELLATION_NOT_AVAILABLE
        )).when(appointmentService).leaveAppointment(1L, 902L);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.deleteJourneyItem(1L, 33L, 332L)
        );

        assertEquals(
            AppointmentErrorCode.CANCELLATION_NOT_AVAILABLE,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).softDeleteJourneyItem(any(), any());
    }

    @Test
    void deleteJourneyItem_throwsNotFoundWhenScheduleDoesNotExist() {
        when(journeyMapper.findJourneyByIdForUpdate(34L)).thenReturn(
            ownedJourney(34L)
        );
        when(journeyMapper.findJourneyItemForUpdate(34L, 341L, 1L)).thenReturn(
            null
        );

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.deleteJourneyItem(1L, 34L, 341L)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_SCHEDULE_NOT_FOUND,
            exception.getErrorCode()
        );
    }

    @Test
    void deleteJourneyItem_throwsForbiddenForAnotherOwnersJourney() {
        Journey journey = ownedJourney(35L);
        journey.setMemberId(2L);
        when(journeyMapper.findJourneyByIdForUpdate(35L)).thenReturn(journey);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.deleteJourneyItem(1L, 35L, 351L)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_FORBIDDEN,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).findJourneyItemForUpdate(
            any(),
            any(),
            any()
        );
    }

    @Test
    void deleteJourney_cancelsParticipantsAndSoftDeletesOwnedData() {
        when(journeyMapper.findJourneyByIdForUpdate(40L)).thenReturn(
            ownedJourney(40L)
        );
        when(journeyMapper.findConfirmedJourneyItemsForUpdate(40L, 1L))
            .thenReturn(
                List.of(
                    journeyItem(401L, "CONFIRMED", 910L, 2L),
                    journeyItem(402L, "CONFIRMED", 911L, 3L)
                )
            );
        when(journeyMapper.softDeleteJourney(40L)).thenReturn(1);

        journeyService.deleteJourney(1L, 40L);

        verify(appointmentService).leaveAppointment(1L, 910L);
        verify(appointmentService).leaveAppointment(1L, 911L);
        verify(journeyMapper).softDeleteJourneyItemsByTripId(40L);
        verify(journeyMapper).softDeleteRegionsByTripId(40L);
        verify(journeyMapper).softDeleteReportsByTripId(40L);
        verify(journeyMapper).softDeleteExpenseLinksByTripId(40L);
        verify(journeyMapper).softDeleteJourney(40L);
    }

    @Test
    void deleteJourney_prechecksEveryHostBeforeCancellation() {
        when(journeyMapper.findJourneyByIdForUpdate(41L)).thenReturn(
            ownedJourney(41L)
        );
        when(journeyMapper.findConfirmedJourneyItemsForUpdate(41L, 1L))
            .thenReturn(
                List.of(
                    journeyItem(411L, "CONFIRMED", 920L, 2L),
                    journeyItem(412L, "CONFIRMED", 921L, 1L)
                )
            );

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.deleteJourney(1L, 41L)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_APPOINTMENT_HOST_DELETE_CONFLICT,
            exception.getErrorCode()
        );
        verifyNoInteractions(appointmentService);
        verify(journeyMapper, never()).softDeleteJourneyItemsByTripId(any());
        verify(journeyMapper, never()).softDeleteJourney(any());
    }

    @Test
    void deleteJourney_stopsBeforeSoftDeleteWhenCancellationFails() {
        when(journeyMapper.findJourneyByIdForUpdate(42L)).thenReturn(
            ownedJourney(42L)
        );
        when(journeyMapper.findConfirmedJourneyItemsForUpdate(42L, 1L))
            .thenReturn(
                List.of(journeyItem(421L, "CONFIRMED", 930L, 2L))
            );
        doThrow(new BusinessException(
            AppointmentErrorCode.CANCELLATION_NOT_AVAILABLE
        )).when(appointmentService).leaveAppointment(1L, 930L);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.deleteJourney(1L, 42L)
        );

        assertEquals(
            AppointmentErrorCode.CANCELLATION_NOT_AVAILABLE,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).softDeleteJourneyItemsByTripId(any());
        verify(journeyMapper, never()).softDeleteJourney(any());
    }

    @Test
    void deleteJourney_throwsNotFoundWhenJourneyDoesNotExist() {
        when(journeyMapper.findJourneyByIdForUpdate(43L)).thenReturn(null);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.deleteJourney(1L, 43L)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_NOT_FOUND,
            exception.getErrorCode()
        );
        verify(journeyMapper, never())
            .findConfirmedJourneyItemsForUpdate(any(), any());
    }

    @Test
    void createJourney_insertsNormalizedRegionsByDisplayOrder() {
        JourneyCreateRequest request = validRequest();
        request.setRegions(List.of(
            new JourneyRegionRequest("BUSAN", "Busan", 1),
            new JourneyRegionRequest(" SEOUL ", " Seoul ", 0)
        ));
        List<List<TripRegion>> insertedRegions = new ArrayList<>();

        doAnswer(invocation -> {
            Journey journey = invocation.getArgument(0);
            journey.setTripId(11L);
            return null;
        }).when(journeyMapper).insertJourney(any(Journey.class));
        doAnswer(invocation -> {
            insertedRegions.add(invocation.getArgument(0));
            return null;
        }).when(journeyMapper).insertRegions(anyList());

        JourneyResponse result = journeyService.createJourney(1L, request);

        assertEquals("SEOUL", insertedRegions.get(0).get(0).getRegionCode());
        assertEquals("Seoul", insertedRegions.get(0).get(0).getRegionName());
        assertEquals(1, insertedRegions.get(0).get(1).getDisplayOrder());
        assertEquals(2, result.getRegions().size());
        assertEquals("SEOUL", result.getRegions().get(0).getRegionCode());
    }

    @Test
    void createJourney_throwsInvalidInput_whenDatesAreReversed() {
        JourneyCreateRequest request = validRequest();
        request.setStartDate(LocalDate.of(2026, 4, 2));

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.createJourney(1L, request)
        );

        assertEquals(
            JourneyErrorCode.INVALID_JOURNEY_INPUT,
            exception.getErrorCode()
        );
        verifyNoInteractions(journeyMapper);
    }

    @Test
    void createJourney_throwsInvalidInput_whenRegionCodeIsDuplicated() {
        JourneyCreateRequest request = validRequest();
        request.setRegions(List.of(
            new JourneyRegionRequest("SEOUL", "Seoul", 0),
            new JourneyRegionRequest("seoul", "Seoul again", 1)
        ));

        assertThrows(
            BusinessException.class,
            () -> journeyService.createJourney(1L, request)
        );
        verifyNoInteractions(journeyMapper);
    }

    @Test
    void createJourney_throwsInvalidInput_whenBudgetIsNegative() {
        JourneyCreateRequest request = validRequest();
        request.setBudgetAmount(BigDecimal.valueOf(-1));

        assertThrows(
            BusinessException.class,
            () -> journeyService.createJourney(1L, request)
        );
        verifyNoInteractions(journeyMapper);
    }

    @Test
    void createJourney_throwsInvalidInput_whenBudgetExceedsDatabaseScale() {
        JourneyCreateRequest request = validRequest();
        request.setBudgetAmount(new BigDecimal("1000.00001"));

        assertThrows(
            BusinessException.class,
            () -> journeyService.createJourney(1L, request)
        );
        verifyNoInteractions(journeyMapper);
    }

    @Test
    void createJourney_throwsInvalidInput_whenRegionFieldsAreInvalid() {
        JourneyCreateRequest request = validRequest();
        request.setRegions(List.of(
            new JourneyRegionRequest("SEOUL", " ", -1)
        ));

        assertThrows(
            BusinessException.class,
            () -> journeyService.createJourney(1L, request)
        );
        verifyNoInteractions(journeyMapper);
    }

    @Test
    void getJourney_returnsOwnedJourneyWithEmptyRegions() {
        Journey journey = Journey.builder()
            .tripId(20L)
            .memberId(1L)
            .title("Seoul Foodie Week")
            .startDate(LocalDate.of(2026, 3, 28))
            .endDate(LocalDate.of(2026, 4, 1))
            .build();
        when(journeyMapper.findJourneyById(20L)).thenReturn(journey);
        when(journeyMapper.findRegionsByTripId(20L)).thenReturn(null);
        when(journeyMapper.findCurrentSpentAmount(20L, 1L))
            .thenReturn(new BigDecimal("1284500.0000"));

        JourneyDetailResponse result = journeyService.getJourney(1L, 20L);

        assertEquals(20L, result.getTripId());
        assertEquals(List.of(), result.getRegions());
        assertEquals(
            new BigDecimal("1284500.0000"),
            result.getSpentAmount()
        );
    }

    @Test
    void getJourney_returnsZeroSpentAmount_whenMapperReturnsNull() {
        Journey journey = Journey.builder()
            .tripId(21L)
            .memberId(1L)
            .title("Empty spending journey")
            .startDate(LocalDate.of(2026, 8, 1))
            .endDate(LocalDate.of(2026, 8, 2))
            .build();
        when(journeyMapper.findJourneyById(21L)).thenReturn(journey);
        when(journeyMapper.findRegionsByTripId(21L)).thenReturn(List.of());
        when(journeyMapper.findCurrentSpentAmount(21L, 1L)).thenReturn(null);

        JourneyDetailResponse result = journeyService.getJourney(1L, 21L);

        assertEquals(BigDecimal.ZERO, result.getSpentAmount());
    }

    @Test
    void getJourneys_returnsOnlySummaryFields() {
        when(journeyMapper.findJourneysByMemberId(1L)).thenReturn(List.of(
            Journey.builder()
                .tripId(20L)
                .memberId(1L)
                .title("Seoul Foodie Week")
                .startDate(LocalDate.of(2026, 3, 28))
                .endDate(LocalDate.of(2026, 4, 1))
                .eventCount(3L)
                .placeCount(5L)
                .coverImageUrl("https://cdn.example.com/events/301.jpg")
                .build()
        ));

        List<JourneySummaryResponse> result = journeyService.getJourneys(1L);

        assertEquals(1, result.size());
        assertEquals(20L, result.get(0).getTripId());
        assertEquals("Seoul Foodie Week", result.get(0).getTitle());
        assertEquals(LocalDate.of(2026, 3, 28), result.get(0).getStartDate());
        assertEquals(3L, result.get(0).getEventCount());
        assertEquals(5L, result.get(0).getPlaceCount());
        assertEquals(
            "https://cdn.example.com/events/301.jpg",
            result.get(0).getCoverImageUrl()
        );
    }

    /*
     * 담긴 항목이 없거나 모두 썸네일이 없는 여정이 있다. 커버는 썸네일이 있는 항목까지
     * 건너뛰며 찾으므로 이 자리가 자주 오지는 않지만, 항목이 하나도 없는 여정에서는
     * 반드시 온다. 화면이 자리표시로 갈아탈 수 있도록 빈 문자열이 아니라 null로 내려간다.
     */
    @Test
    void getJourneys_leavesCoverImageNull_whenNoItemHasThumbnail() {
        when(journeyMapper.findJourneysByMemberId(1L)).thenReturn(List.of(
            Journey.builder()
                .tripId(21L)
                .memberId(1L)
                .title("Jeju Island")
                .startDate(LocalDate.of(2026, 7, 18))
                .endDate(LocalDate.of(2026, 7, 27))
                .eventCount(0L)
                .placeCount(0L)
                .build()
        ));

        List<JourneySummaryResponse> result = journeyService.getJourneys(1L);

        assertNull(result.get(0).getCoverImageUrl());
    }

    @Test
    void getJourney_throwsNotFound_whenJourneyDoesNotExist() {
        when(journeyMapper.findJourneyById(30L)).thenReturn(null);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.getJourney(1L, 30L)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_NOT_FOUND,
            exception.getErrorCode()
        );
    }

    @Test
    void getJourney_throwsForbidden_whenJourneyHasDifferentOwner() {
        Journey journey = Journey.builder()
            .tripId(40L)
            .memberId(2L)
            .build();
        when(journeyMapper.findJourneyById(40L)).thenReturn(journey);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.getJourney(1L, 40L)
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_FORBIDDEN,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).findRegionsByTripId(40L);
        verify(journeyMapper, never()).findCurrentSpentAmount(40L, 1L);
    }

    @Test
    void existsJourneyItem_returnsMapperResult_whenJourneyIsOwned() {
        Journey journey = Journey.builder()
            .tripId(20L)
            .memberId(1L)
            .build();
        when(journeyMapper.findJourneyById(20L)).thenReturn(journey);
        when(journeyMapper.existsJourneyItem(20L, 100L, LocalDate.of(2026, 8, 21)))
            .thenReturn(true);
        when(journeyMapper.existsAppointmentJourneyItem(
            20L, 100L, LocalDate.of(2026, 8, 21)
        )).thenReturn(true);

        JourneyItemExistsResponse result = journeyService.existsJourneyItem(
            1L, 20L, 100L, LocalDate.of(2026, 8, 21)
        );

        assertEquals(true, result.isExists());
        assertEquals(true, result.isAppointmentLinked());
    }

    // 담아만 둔 자리는 약속 항목으로 승격되므로 약속 생성을 막지 않는다. 두 값을
    // 한 값으로 합치면 담아 둔 장소로는 약속을 만들 수 없게 된다.
    @Test
    void existsJourneyItem_reportsAppointmentLinkedFalse_whenItemIsOnlyAdded() {
        Journey journey = Journey.builder()
            .tripId(20L)
            .memberId(1L)
            .build();
        when(journeyMapper.findJourneyById(20L)).thenReturn(journey);
        when(journeyMapper.existsJourneyItem(20L, 100L, LocalDate.of(2026, 8, 21)))
            .thenReturn(true);
        when(journeyMapper.existsAppointmentJourneyItem(
            20L, 100L, LocalDate.of(2026, 8, 21)
        )).thenReturn(false);

        JourneyItemExistsResponse result = journeyService.existsJourneyItem(
            1L, 20L, 100L, LocalDate.of(2026, 8, 21)
        );

        assertEquals(true, result.isExists());
        assertEquals(false, result.isAppointmentLinked());
    }

    @Test
    void existsJourneyItem_throwsForbidden_whenJourneyHasDifferentOwner() {
        Journey journey = Journey.builder()
            .tripId(20L)
            .memberId(2L)
            .build();
        when(journeyMapper.findJourneyById(20L)).thenReturn(journey);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.existsJourneyItem(
                1L, 20L, 100L, LocalDate.of(2026, 8, 21)
            )
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_FORBIDDEN,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).existsJourneyItem(any(), any(), any());
    }

    @Test
    void existsJourneyItem_rejectsNonPositiveItemId() {
        Journey journey = Journey.builder()
            .tripId(20L)
            .memberId(1L)
            .build();
        when(journeyMapper.findJourneyById(20L)).thenReturn(journey);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.existsJourneyItem(
                1L, 20L, 0L, LocalDate.of(2026, 8, 21)
            )
        );

        assertEquals(
            JourneyErrorCode.INVALID_JOURNEY_INPUT,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).existsJourneyItem(any(), any(), any());
    }

    @Test
    void getTimeline_returnsEmptyTimeline_whenJourneyHasNoItems() {
        when(journeyMapper.findJourneyById(50L)).thenReturn(ownedJourney(50L));
        when(journeyMapper.findTimelineItemsByTripId(50L, "en"))
            .thenReturn(null);

        JourneyTimelineResponse result = journeyService.getTimeline(
            1L,
            50L,
            null
        );

        assertEquals(50L, result.getTripId());
        assertEquals(List.of(), result.getTimeline());
    }

    @Test
    void getTimeline_groupsAndSortsItemsWithDisplayModels() {
        JourneyTimelineItem laterDate = timelineItem(
            103L,
            LocalDate.of(2026, 4, 2),
            0,
            "PLACE"
        );
        laterDate.setTitle("Gwangjang Market");
        laterDate.setPlaceKind("MARKET");
        laterDate.setAddressDetail("Gate 2");
        laterDate.setMenuSummary("Bindaetteok");
        laterDate.setPlaceActive(true);
        laterDate.setAppointmentId(900L);
        laterDate.setActivityStartAt(
            LocalDateTime.of(2026, 4, 2, 10, 0)
        );
        laterDate.setActivityEndAt(
            LocalDateTime.of(2026, 4, 2, 12, 0)
        );
        laterDate.setAppointmentStatus("CONFIRMED");
        laterDate.setStatus("CONFIRMED");

        JourneyTimelineItem second = timelineItem(
            102L,
            LocalDate.of(2026, 4, 1),
            1,
            "EVENT"
        );
        second.setTitle("Night Concert");

        JourneyTimelineItem first = timelineItem(
            101L,
            LocalDate.of(2026, 4, 1),
            0,
            "EVENT"
        );
        first.setTitle("Spring Festival");
        first.setEventKind("FESTIVAL");
        first.setEventStartDate(LocalDate.of(2026, 4, 1));
        first.setEventEndDate(LocalDate.of(2026, 4, 3));
        first.setOrganizer("Seoul City");
        first.setEventReservationUrl("https://example.com/reserve");
        first.setVenueName("City Hall");

        when(journeyMapper.findJourneyById(60L)).thenReturn(ownedJourney(60L));
        when(journeyMapper.findTimelineItemsByTripId(60L, "zh-TW")).thenReturn(
            List.of(laterDate, second, first)
        );

        JourneyTimelineResponse result = journeyService.getTimeline(
            1L,
            60L,
            "ZH-tw"
        );

        assertEquals(2, result.getTimeline().size());
        assertEquals(
            LocalDate.of(2026, 4, 1),
            result.getTimeline().get(0).getVisitDate()
        );
        assertEquals(101L, result.getTimeline().get(0).getItems().get(0)
            .getTripItemId());
        assertEquals("FESTIVAL", result.getTimeline().get(0).getItems().get(0)
            .getEventDetail().getEventKind());
        assertEquals(List.of(), result.getTimeline().get(0).getItems().get(0)
            .getExploreItem().getImageUrls());
        assertNull(result.getTimeline().get(0).getItems().get(0)
            .getPlaceDetail());
        assertNotNull(result.getTimeline().get(1).getItems().get(0)
            .getPlaceDetail());
        assertNotNull(result.getTimeline().get(1).getItems().get(0)
            .getAppointment());
        assertEquals(900L, result.getTimeline().get(1).getItems().get(0)
            .getAppointment().getAppointmentId());
    }

    @Test
    void getTimeline_throwsNotFound_whenJourneyDoesNotExist() {
        when(journeyMapper.findJourneyById(70L)).thenReturn(null);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.getTimeline(1L, 70L, "en")
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_NOT_FOUND,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).findTimelineItemsByTripId(any(), any());
    }

    @Test
    void getTimeline_throwsForbidden_whenJourneyHasDifferentOwner() {
        Journey journey = ownedJourney(80L);
        journey.setMemberId(2L);
        when(journeyMapper.findJourneyById(80L)).thenReturn(journey);

        BusinessException exception = assertThrows(
            BusinessException.class,
            () -> journeyService.getTimeline(1L, 80L, "en")
        );

        assertEquals(
            JourneyErrorCode.JOURNEY_FORBIDDEN,
            exception.getErrorCode()
        );
        verify(journeyMapper, never()).findTimelineItemsByTripId(any(), any());
    }

    private Journey ownedJourney(Long tripId) {
        return Journey.builder()
            .tripId(tripId)
            .memberId(1L)
            .title("Seoul Foodie Week")
            .startDate(LocalDate.of(2026, 3, 28))
            .endDate(LocalDate.of(2026, 4, 3))
            .build();
    }

    private JourneyItem journeyItem(
        Long tripItemId,
        String status,
        Long appointmentId,
        Long hostMemberId
    ) {
        return JourneyItem.builder()
            .tripItemId(tripItemId)
            .tripId(30L)
            .itemId(300L)
            .tripItemStatus(status)
            .appointmentId(appointmentId)
            .appointmentHostMemberId(hostMemberId)
            .build();
    }

    private JourneyTimelineItem timelineItem(
        Long tripItemId,
        LocalDate visitDate,
        int displayOrder,
        String itemType
    ) {
        return JourneyTimelineItem.builder()
            .tripItemId(tripItemId)
            .itemId(tripItemId + 1000)
            .visitDate(visitDate)
            .status("ADDED")
            .displayOrder(displayOrder)
            .itemType(itemType)
            .region1("Seoul")
            .addressRoad("1 Jong-ro")
            .build();
    }

    /** 운영 기간을 가진 EVENT 항목. `endDate`가 null이면 상시 이벤트다. */
    private JourneyExploreItem eventItem(LocalDate startDate, LocalDate endDate) {
        return JourneyExploreItem.builder()
            .itemId(300L)
            .itemType("EVENT")
            .startDate(startDate)
            .endDate(endDate)
            .build();
    }

    /** 담기가 끝까지 성공하도록 mapper를 세운다. */
    private void stubSuccessfulItemInsert(
        JourneyItemCreateRequest request,
        JourneyExploreItem exploreItem,
        String itemType
    ) {
        when(journeyMapper.findJourneyByIdForUpdate(90L)).thenReturn(
            ownedJourney(90L)
        );
        when(journeyMapper.findAvailableExploreItemById(300L)).thenReturn(
            exploreItem
        );
        when(journeyMapper.existsJourneyItem(
            90L,
            300L,
            request.getVisitDate()
        )).thenReturn(false);
        doAnswer(invocation -> {
            JourneyItem item = invocation.getArgument(0);
            item.setTripItemId(901L);
            return null;
        }).when(journeyMapper).insertJourneyItem(any(JourneyItem.class));
        when(journeyMapper.findJourneyItemById(901L)).thenReturn(
            JourneyItem.builder()
                .tripItemId(901L)
                .tripId(90L)
                .itemId(300L)
                .itemType(itemType)
                .visitDate(request.getVisitDate())
                .tripItemStatus("ADDED")
                .displayOrder(0)
                .createdAt(LocalDateTime.of(2026, 4, 1, 10, 0))
                .build()
        );
    }

    private JourneyItemCreateRequest itemRequest() {
        JourneyItemCreateRequest request = new JourneyItemCreateRequest();
        request.setItemId(300L);
        request.setVisitDate(LocalDate.of(2026, 4, 1));
        return request;
    }

    private JourneyCreateRequest validRequest() {
        JourneyCreateRequest request = new JourneyCreateRequest();
        request.setTitle(" Seoul Foodie Week ");
        request.setStartDate(LocalDate.of(2026, 3, 28));
        request.setEndDate(LocalDate.of(2026, 4, 1));
        request.setBudgetAmount(BigDecimal.valueOf(1000));
        request.setCompanionPreference("ONE_TO_ONE");
        return request;
    }

    private JourneyUpdateRequest validUpdateRequest() {
        JourneyUpdateRequest request = new JourneyUpdateRequest();
        request.setTitle("Updated Seoul Journey");
        request.setStartDate(LocalDate.of(2026, 3, 28));
        request.setEndDate(LocalDate.of(2026, 4, 3));
        request.setBudgetAmount(BigDecimal.valueOf(2000));
        request.setCompanionPreference("FRIENDS");
        request.setRegions(List.of());
        return request;
    }
}
