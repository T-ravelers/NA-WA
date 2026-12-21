package me.nawa.appointment.mapper;

import me.nawa.appointment.dto.request.AppointmentSearchRequest;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AppointmentMapperXmlTest {
    private static final String MAPPER_RESOURCE =
            "me/nawa/appointment/mapper/AppointmentMapper.xml";

    @Test
    void mapperXml_registersAppointmentReadStatements() throws Exception {
        Configuration configuration = configuration();

        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.findAvailableItem"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.insertAppointment"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.insertAppointmentMember"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.searchAppointments"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.existsOverlappingAppointmentInTrip"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.countAppointments"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.findAppointmentById"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.findActiveMembersByAppointmentId"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.findAppointmentByIdForUpdate"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.findMemberByAppointmentAndMemberForUpdate"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.findMemberByAppointmentAndMember"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.findMemberByIdForUpdate"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.markMemberLeft"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.findMyOngoingAppointments"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.updateAppointmentStatus"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.markMemberActive"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.startDueAppointments"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.updateAttendance"
        ));
        assertTrue(configuration.hasStatement(
                "me.nawa.appointment.mapper.AppointmentMapper.findLeftNoShowMembersByAppointmentId"
        ));
    }

    // 약속 생성 관문이 저장 status를 보면, 적재 값이 'ENDED'인데 운영 기간은 남은
    // Event가 목록·상세에는 진행 중으로 보이면서 약속만 만들어지지 않는다. 여정
    // 담기(JourneyMapper)와 같은 날짜 조건을 쓴다.
    @Test
    void findAvailableItem_usesOperatingPeriodInsteadOfStoredStatus()
            throws Exception {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("itemId", 1L);
        parameters.put("today", LocalDate.now());

        String sql = boundSql("findAvailableItem", parameters);

        assertTrue(sql.contains("e.end_date IS NULL OR e.end_date >= ?"));
        assertFalse(sql.contains("e.status"));
        assertFalse(sql.contains("CURRENT_DATE()"));
        // Place는 여전히 운영 여부로 가른다 — 기간 개념이 없다.
        assertTrue(sql.contains("p.is_active = TRUE"));
    }

    // 활동 중 탈퇴로 굳은 노쇼만 골라야 한다 — 마감 전 정상 탈퇴(LEFT +
    // attendance PENDING)가 섞이면 환급이 끝난 보증금을 다시 분배하려 든다.
    @Test
    void findLeftNoShowMembers_onlyTargetsLeftNoShowMembers() throws Exception {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("appointmentId", 1L);

        String sql = boundSql("findLeftNoShowMembersByAppointmentId", parameters);

        assertTrue(sql.contains("membership_status = 'LEFT'"));
        assertTrue(sql.contains("attendance_status = 'NO_SHOW'"));
    }

    @Test
    void updateAttendance_onlyTargetsActivePendingMembers() throws Exception {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("appointmentMemberId", 1L);
        parameters.put("attendanceStatus", me.nawa.deposit.domain.AttendanceStatus.ATTENDED);
        parameters.put("confirmedAt", LocalDateTime.now());

        String sql = boundSql("updateAttendance", parameters);

        assertTrue(sql.contains("attendance_status = ?"));
        assertTrue(sql.contains("membership_status = 'ACTIVE'"));
        assertTrue(sql.contains("attendance_status = 'PENDING'"));
    }

    // 정원이 차지 않아 RECRUITING에 남아 있는 약속도 활동 시작 시각이 되면
    // IN_PROGRESS로 넘어가야 한다. 참여 마감이 없어진 뒤로 그런 약속은 FULL을
    // 거치지 않으므로, IN 목록에서 RECRUITING이 빠지면 영원히 모집 중으로 남는다.
    @Test
    void startDueAppointments_targetsRecruitingAndFullPastActivityStart()
            throws Exception {
        String sql = boundSql(
                "startDueAppointments",
                Map.of("now", LocalDateTime.now())
        );

        assertTrue(sql.contains("appointment_status = 'IN_PROGRESS'"));
        assertTrue(sql.contains("appointment_status IN ('RECRUITING', 'FULL')"));
        assertTrue(sql.contains("activity_start_at <="));
    }

    @Test
    void updateAppointmentStatus_guardsOnFromStatus() throws Exception {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("appointmentId", 1L);
        parameters.put("fromStatus", me.nawa.appointment.domain.AppointmentStatus.PAYMENT_PENDING);
        parameters.put("toStatus", me.nawa.appointment.domain.AppointmentStatus.RECRUITING);

        String sql = boundSql("updateAppointmentStatus", parameters);

        assertTrue(sql.contains("appointment_status = ?"));
        assertTrue(sql.contains("WHERE appointment_id = ?"));
    }

    @Test
    void markMemberActive_onlyTransitionsFromPending() throws Exception {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("appointmentMemberId", 1L);

        String sql = boundSql("markMemberActive", parameters);

        assertTrue(sql.contains("membership_status = 'ACTIVE'"));
        assertTrue(sql.contains("membership_status = 'PENDING'"));
    }

    @Test
    void appointmentList_withoutOptionalFilters_keepsOnlyBaseConditions()
            throws Exception {
        AppointmentSearchRequest request = new AppointmentSearchRequest();
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("request", request);
        parameters.put("offset", 0);
        parameters.put("now", LocalDateTime.now());

        String sql = boundSql("searchAppointments", parameters);

        assertTrue(sql.contains("a.deleted_at IS NULL"));
        assertFalse(sql.contains("a.item_id = ?"));
        assertFalse(sql.contains("a.appointment_status = ?"));
    }

    // 끝난 약속 제외는 LIMIT 앞에 있어야 한다. 받은 쪽에서 거르면 끝난 약속이 차지한
    // 자리만큼 페이지가 비고, 끝난 약속만으로 채워진 페이지는 다음 페이지에 모집 중
    // 약속이 있어도 0건이 된다.
    @Test
    void appointmentList_withoutStatusFilter_excludesCompletedBeforeLimit()
            throws Exception {
        AppointmentSearchRequest request = new AppointmentSearchRequest();
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("request", request);
        parameters.put("offset", 0);
        parameters.put("now", LocalDateTime.now());

        String sql = boundSql("searchAppointments", parameters);

        int excluded = sql.indexOf("a.appointment_status <> 'COMPLETED'");
        assertTrue(excluded >= 0);
        assertTrue(excluded < sql.indexOf("LIMIT"));
    }

    // 개수는 카드와 같은 조건에서 나와야 한다. 한쪽만 완료를 빼면 "N appointments"와
    // 실제로 보이는 카드 수가 어긋난다.
    @Test
    void appointmentCount_withoutStatusFilter_excludesCompletedToo()
            throws Exception {
        AppointmentSearchRequest request = new AppointmentSearchRequest();
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("request", request);

        String sql = boundSql("countAppointments", parameters);

        assertTrue(sql.contains("a.appointment_status <> 'COMPLETED'"));
    }

    // 완료만 찾는 요청까지 막으면 상태 검색이 반쪽이 된다.
    @Test
    void appointmentList_withStatusFilter_looksAtThatStatusOnly() throws Exception {
        AppointmentSearchRequest request = new AppointmentSearchRequest();
        request.setStatus(me.nawa.appointment.domain.AppointmentStatus.COMPLETED);
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("request", request);
        parameters.put("offset", 0);
        parameters.put("now", LocalDateTime.now());

        String sql = boundSql("searchAppointments", parameters);

        assertTrue(sql.contains("a.appointment_status = ?"));
        assertFalse(sql.contains("a.appointment_status <> 'COMPLETED'"));
    }

    // 다가오는 약속과 이미 시작한 약속의 경계는 애플리케이션이 넘긴 값으로 갈려야 한다.
    // DB 시계로 돌아가면 DB 컨테이너 시간대가 어긋난 만큼 경계 근처의 약속이 반대쪽에 선다.
    @Test
    void appointmentList_ordersUpcomingFirstByBoundParameterNotDatabaseClock()
            throws Exception {
        AppointmentSearchRequest request = new AppointmentSearchRequest();
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("request", request);
        parameters.put("offset", 0);
        parameters.put("now", LocalDateTime.now());

        String sql = boundSql("searchAppointments", parameters);

        assertFalse(sql.contains("NOW()"));
        assertTrue(sql.contains("ORDER BY (a.activity_start_at < ?)"));
    }

    // 시각은 정렬에만 쓴다. 검색 조건에 들어가면 개수와 카드의 대상이 갈라져
    // "N appointments"와 보이는 카드가 어긋난다.
    @Test
    void appointmentCount_doesNotDependOnCurrentTime() throws Exception {
        AppointmentSearchRequest request = new AppointmentSearchRequest();
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("request", request);

        String sql = boundSql("countAppointments", parameters);

        assertFalse(sql.contains("activity_start_at"));
    }

    @Test
    void activeMemberList_excludesPendingAndLeftMembers() throws Exception {
        String sql = boundSql(
                "findActiveMembersByAppointmentId",
                Map.of("appointmentId", 1L)
        );

        assertTrue(sql.contains("am.membership_status = 'ACTIVE'"));
        assertTrue(sql.contains("am.deleted_at IS NULL"));
    }

    @Test
    void myOngoingAppointmentList_filtersByActiveTripLinkedInProgressMembership()
            throws Exception {
        String sql = boundSql(
                "findMyOngoingAppointments",
                Map.of("memberId", 1L)
        );

        assertTrue(sql.contains("am.membership_status = 'ACTIVE'"));
        assertTrue(sql.contains("am.trip_id IS NOT NULL"));
        // 활동이 끝나도 방장이 출석을 확정하기 전까지는 공동결제 대상으로 남는다.
        // 종료 전이를 DB에 적기 시작하면서 그 구간의 상태가 갈렸을 뿐이라, 한
        // 상태만 보면 활동이 끝나는 순간 목록에서 사라진다.
        assertTrue(sql.contains(
                "a.appointment_status IN ('IN_PROGRESS', 'AWAITING_ATTENDANCE')"
        ));
    }

    @Test
    void myOngoingAppointmentList_classifiesByBoundParameterNotDatabaseClock()
            throws Exception {
        String sql = boundSql(
                "findMyOngoingAppointments",
                Map.of("memberId", 1L, "includeAll", true, "now", LocalDateTime.now())
        );

        // 예정/지난 경계는 애플리케이션이 넘긴 값으로 갈려야 한다. DB 시계로 돌아가면
        // DB 컨테이너 시간대가 어긋난 만큼 목록 순서가 뒤집힌다.
        assertFalse(sql.contains("NOW()"));
        assertTrue(sql.contains("ORDER BY (a.activity_start_at < ?)"));
    }

    private static Configuration configuration() throws Exception {
        Configuration configuration = new Configuration();
        try (InputStream input = Resources.getResourceAsStream(MAPPER_RESOURCE)) {
            new XMLMapperBuilder(
                    input,
                    configuration,
                    MAPPER_RESOURCE,
                    configuration.getSqlFragments()
            ).parse();
        }
        return configuration;
    }

    private static String boundSql(
            String statementId,
            Map<String, Object> parameters) throws Exception {
        MappedStatement statement = configuration().getMappedStatement(
                "me.nawa.appointment.mapper.AppointmentMapper." + statementId
        );
        BoundSql boundSql = statement.getBoundSql(parameters);
        return boundSql.getSql();
    }
}
