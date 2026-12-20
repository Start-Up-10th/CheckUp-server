package com.checkup.checkup.domain.attendance.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.checkup.checkup.domain.attendance.dto.response.MyAttendanceResponse;
import com.checkup.checkup.domain.attendance.entity.AttendanceMethod;
import com.checkup.checkup.domain.attendance.entity.AttendancePurpose;
import com.checkup.checkup.domain.attendance.entity.AttendanceRecordResult;
import com.checkup.checkup.domain.attendance.entity.OutingRecordResult;
import com.checkup.checkup.domain.attendance.repository.AttendanceRepository;
import com.checkup.checkup.domain.member.entity.Student;
import com.checkup.checkup.domain.volunteer.service.ConsecutiveVolunteerService;
import com.checkup.checkup.domain.member.repository.StudentRepository;
import com.checkup.checkup.domain.member.service.StudentIdCache;
import com.checkup.checkup.domain.notification.entity.NotificationType;
import com.checkup.checkup.domain.notification.service.NotificationService;
import com.checkup.checkup.global.exception.CustomException;
import com.checkup.checkup.global.exception.ErrorCode;
import com.checkup.checkup.global.time.OperatingDayCalculator;

import lombok.RequiredArgsConstructor;

/**
 * 출석 기록을 담당한다. QR·얼굴 인식은 인증 성공 후 이 서비스로 출석을 확정하고, 관리자 수동 수정도 이 서비스로 저장한다.
 * 학생 본인의 오늘 출석 조회도 여기서 한다.
 */
@Service
@RequiredArgsConstructor
public class AttendanceService {

    private static final Duration MAX_CLOCK_SKEW = Duration.ofSeconds(5);

    private final AttendanceRepository attendanceRepository;
    private final OperatingDayCalculator operatingDayCalculator;
    private final Clock clock;
    private final NotificationService notificationService;
    private final StudentRepository studentRepository;
    private final StudentIdCache studentIdCache;
    private final AttendanceHistoryService attendanceHistoryService;
    private final ConsecutiveVolunteerService consecutiveVolunteerService;

    /**
     * 자동 인증 성공을 출석으로 기록한다. 동시에 여러 요청이 와도 한 번만 기록된다.
     * 새로 기록했을 때만 같은 트랜잭션에서 출석 완료 알림을 만든다. 중복·늦은 인증은 알림을 만들지 않는다(REQ-ATT-002).
     *
     * 운영일은 호출하는 쪽이 넘기지 않고 인증 시각으로 계산한다. 그 운영일이 오늘이 아니면
     * 늦게 도착한 지난 인증이라 기록하지 않는다(REQ-ATT-007). 인증 시각이 서버 현재 시각보다
     * 5초 넘게 늦으면 기기 시계 오차로 보고 기록하지 않고, 5초 이내로 늦으면 서버 현재 시각으로 낮춰 기록한다
     * (REQ-ATT-002 시계 보정). 미래 시각이 {@code first_verified_at}에 남거나 수동 수정을 덮어쓰지 않게 하기 위해서다.
     *
     * 기록하지 못했을 때 {@code ALREADY_ATTENDED}와 {@code SUPERSEDED_BY_MANUAL}을 가르는 조회는
     * 저장 쿼리와 같은 트랜잭션에서 실행된다. {@code ON CONFLICT DO UPDATE}는 조건이 거짓이라 수정하지 않은
     * 행도 트랜잭션이 끝날 때까지 잠그므로, 그 사이에 다른 트랜잭션이 행을 바꿀 수 없다.
     *
     * @param studentId  출석할 학생 id
     * @param purpose    출석 용도
     * @param verifiedAt 인증이 발생한 시각
     * @param method     인증 방식
     * @return 기록 결과
     * @throws CustomException 학생이 없으면 {@link ErrorCode#STUDENT_NOT_FOUND}(404), 필수 동의가 없거나 호실이 없으면
     *                         {@link ErrorCode#FORBIDDEN}(403). QR·얼굴 경로가 먼저 걸러내지만 이 서비스를 직접 부르는
     *                         다른 경로도 동의·호실 없는 학생을 기록하지 못하게 하는 마지막 방어선이다.
     */
    @Transactional
    public AttendanceRecordResult markAttended(
            Long studentId,
            AttendancePurpose purpose,
            Instant verifiedAt,
            AttendanceMethod method
    ) {
        return mark(studentId, null, purpose, verifiedAt, method);
    }

    /**
     * {@link #markAttended}와 같지만, 호출하는 쪽이 방금 읽은 학생을 넘겨 학생을 DB에서 다시 읽지 않는다(#211).
     * 넘겨받은 학생의 필수 동의·호실은 메모리에서 다시 확인하므로 마지막 방어선은 그대로다.
     *
     * @param student    출석할 학생. 호출하는 쪽이 방금 DB에서 읽은 값이어야 한다
     * @throws CustomException 필수 동의가 없거나 호실이 없으면 {@link ErrorCode#FORBIDDEN}(403)
     */
    @Transactional
    public AttendanceRecordResult markAttendedFor(
            Student student,
            AttendancePurpose purpose,
            Instant verifiedAt,
            AttendanceMethod method
    ) {
        return mark(student.getId(), student, purpose, verifiedAt, method);
    }

    private AttendanceRecordResult mark(
            Long studentId,
            Student known,
            AttendancePurpose purpose,
            Instant verifiedAt,
            AttendanceMethod method
    ) {
        Instant now = clock.instant();
        if (verifiedAt.isAfter(now.plus(MAX_CLOCK_SKEW))) {
            return AttendanceRecordResult.FUTURE;
        }
        Instant recordedAt = verifiedAt.isAfter(now) ? now : verifiedAt;
        LocalDate operatingDay = operatingDayCalculator.of(recordedAt);
        if (!operatingDay.equals(operatingDayCalculator.today())) {
            return AttendanceRecordResult.STALE;
        }

        if (known == null) {
            verifyEligible(studentId);
        } else {
            verifyEligible(known);
        }

        int changed = attendanceRepository.markAttended(
                studentId, purpose.name(), operatingDay, recordedAt, method.name());
        if (changed == 1) {
            attendanceHistoryService.capture(studentId, purpose, operatingDay);
            notificationService.create(
                    studentId,
                    NotificationType.ATTENDANCE,
                    purpose.name() + ":" + operatingDay,
                    attendanceMessage(purpose));
            consecutiveVolunteerService.onAttendance(studentId, purpose, method, operatingDay, now);
            return AttendanceRecordResult.RECORDED;
        }
        // 이미 출석한 학생이 외출 중이면 다시 들어온 것으로 보고 복귀로 바꾼다. 최초 출석 시각은 그대로다(CheckUp-Client#413).
        boolean returned = attendanceRepository.markReturned(studentId, purpose.name(), operatingDay, recordedAt) == 1;
        boolean attended = returned
                || attendanceRepository.findAttendedStatus(studentId, purpose, operatingDay).orElse(false);
        if (attended) {
            consecutiveVolunteerService.onAttendance(studentId, purpose, method, operatingDay, now);
        }
        if (returned) {
            return AttendanceRecordResult.RETURNED;
        }
        return attended ? AttendanceRecordResult.ALREADY_ATTENDED : AttendanceRecordResult.SUPERSEDED_BY_MANUAL;
    }

    /**
     * 나감 화면(QR·얼굴)의 인증으로 이미 출석한 학생을 외출 중으로 바꾼다(CheckUp-Client#413).
     * 출석하지 않은 학생은 출석을 새로 만들지 않고 {@link OutingRecordResult#NOT_ATTENDED}를 돌려준다.
     * 운영일·시계 오차 판정은 {@link #markAttended}와 같다. 출석 완료 알림은 만들지 않는다.
     *
     * @param student    인증된 학생. 호출하는 쪽이 방금 DB에서 읽은 값이어야 한다
     * @param purpose    출석 용도
     * @param verifiedAt 인증이 발생한 시각
     * @return 기록 결과
     * @throws CustomException 필수 동의가 없거나 호실이 없으면 {@link ErrorCode#FORBIDDEN}(403)
     */
    @Transactional
    public OutingRecordResult markOutFor(Student student, AttendancePurpose purpose, Instant verifiedAt) {
        Instant now = clock.instant();
        if (verifiedAt.isAfter(now.plus(MAX_CLOCK_SKEW))) {
            return OutingRecordResult.FUTURE;
        }
        Instant recordedAt = verifiedAt.isAfter(now) ? now : verifiedAt;
        LocalDate operatingDay = operatingDayCalculator.of(recordedAt);
        if (!operatingDay.equals(operatingDayCalculator.today())) {
            return OutingRecordResult.STALE;
        }
        verifyEligible(student);

        if (attendanceRepository.markOut(student.getId(), purpose.name(), operatingDay, recordedAt) == 1) {
            return OutingRecordResult.OUT;
        }
        return attendanceRepository.findState(student.getId(), purpose, operatingDay)
                .map(state -> {
                    if (!state.attended()) {
                        return OutingRecordResult.NOT_ATTENDED;
                    }
                    return state.outing() ? OutingRecordResult.ALREADY_OUT : OutingRecordResult.SUPERSEDED;
                })
                .orElse(OutingRecordResult.NOT_ATTENDED);
    }

    /**
     * 관리자가 고른 학생별 외출·복귀를 오늘 운영일에 저장한다(CheckUp-Client#413). 기기 없이 나간 학생을 표시할 때 쓴다.
     * 출석 상태인 학생만 바뀐다. 미출석 학생의 외출 요청은 무시한다. 학생 id 순서로 처리해 동시 저장이 서로 기다리지 않게 한다.
     *
     * @param outingByStudentId 학생 id별 외출 여부. 외출이면 true
     * @param purpose           출석 용도
     */
    @Transactional
    public void saveOutingManually(Map<Long, Boolean> outingByStudentId, AttendancePurpose purpose) {
        Instant now = clock.instant();
        LocalDate operatingDay = operatingDayCalculator.of(now);
        new TreeMap<>(outingByStudentId).forEach((studentId, outing) ->
                attendanceRepository.setOutingManually(studentId, purpose.name(), operatingDay, outing, now));
    }

    private void verifyEligible(Long studentId) {
        verifyEligible(studentRepository.findById(studentId)
                .orElseThrow(() -> new CustomException(ErrorCode.STUDENT_NOT_FOUND)));
    }

    private void verifyEligible(Student student) {
        if (!student.isAttendanceEligible()) {
            throw new CustomException(ErrorCode.FORBIDDEN);
        }
    }

    /**
     * 관리자가 고른 학생별 출석 상태를 오늘 운영일에 저장한다(REQ-ATT-006).
     *
     * 상태가 실제로 바뀌는 학생만 수정하고 수정 시각을 남긴다. 이미 같은 상태인 학생은 건드리지 않아,
     * 관리자가 바꾸지 않은 학생의 늦은 인증까지 막지 않는다(DEC-008).
     * 수동으로 새로 출석이 된 학생에게는 자동 인증과 같이 출석 완료 알림을 만든다. 같은 용도·운영일의 알림은 하나다.
     * 출석에서 미출석으로 실제로 바뀐 학생은 같은 용도·운영일의 출석 완료 알림을 지운다(#148). 다시 출석으로 바꾸면 새로 만든다.
     * 여러 관리자가 동시에 저장해도 서로 기다리다 멈추지 않도록 학생 id 순서로 처리한다.
     *
     * @param attendedByStudentId 학생 id별 출석 여부. 출석이면 true
     * @param purpose             출석 용도
     */
    @Transactional
    public void saveManually(Map<Long, Boolean> attendedByStudentId, AttendancePurpose purpose) {
        Instant now = clock.instant();
        LocalDate operatingDay = operatingDayCalculator.of(now);
        String sourceKey = purpose.name() + ":" + operatingDay;
        new TreeMap<>(attendedByStudentId).forEach((studentId, attended) -> {
            if (!attended) {
                if (attendanceRepository.markManuallyAbsent(studentId, purpose.name(), operatingDay, now) == 1) {
                    attendanceHistoryService.capture(studentId, purpose, operatingDay);
                    notificationService.delete(studentId, NotificationType.ATTENDANCE, sourceKey);
                }
                return;
            }
            int changed = attendanceRepository.markManuallyAttended(studentId, purpose.name(), operatingDay, now);
            if (changed == 1) {
                attendanceHistoryService.capture(studentId, purpose, operatingDay);
                notificationService.create(
                        studentId,
                        NotificationType.ATTENDANCE,
                        sourceKey,
                        attendanceMessage(purpose));
            }
        });
    }

    /**
     * 로그인한 학생 본인의 오늘 운영일 출석 상태를 용도별로 조회한다. 기록이 없는 용도는 미출석이다.
     * 학생은 요청 값이 아니라 세션의 회원으로 정해, 다른 학생의 출석을 볼 수 없다.
     *
     * @param memberId 세션의 회원 id
     * @return 오늘 운영일과 기숙사 입소·자습실 출석 상태
     * @throws CustomException 학생이 아니면 {@link ErrorCode#MISSING_STUDENT_INFO}(403)
     */
    @Transactional(readOnly = true)
    public MyAttendanceResponse getMyToday(Long memberId) {
        Long studentId = studentIdCache.findStudentId(memberId)
                .orElseThrow(() -> new CustomException(ErrorCode.MISSING_STUDENT_INFO));
        LocalDate operatingDay = operatingDayCalculator.today();
        return MyAttendanceResponse.of(operatingDay,
                attendanceRepository.findAllByStudentIdAndOperatingDay(studentId, operatingDay));
    }

    /** 출석 완료 알림 문구. */
    private static String attendanceMessage(AttendancePurpose purpose) {
        return switch (purpose) {
            case DORMITORY -> "기숙사 출석이 완료됐어요";
            case STUDY_ROOM -> "자습실 출석이 완료됐어요";
        };
    }

    /**
     * 오늘 운영일 전의 출석 기록을 지운다. 수동 출석 상태도 같은 행에 있어 함께 지워진다(REQ-ATT-007).
     * 지운 뒤 늦게 도착한 전날 인증은 {@link #markAttended}가 STALE로 버려 기록을 되살리지 않는다.
     *
     * @return 지운 행 수
     */
    @Transactional
    public int deleteExpired() {
        LocalDate today = operatingDayCalculator.today();
        attendanceHistoryService.archiveAndPrune(today);
        return attendanceRepository.deleteByOperatingDayBefore(today);
    }
}
