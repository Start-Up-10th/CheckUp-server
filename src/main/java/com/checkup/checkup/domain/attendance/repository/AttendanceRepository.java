package com.checkup.checkup.domain.attendance.repository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.checkup.checkup.domain.attendance.entity.Attendance;
import com.checkup.checkup.domain.attendance.entity.AttendancePurpose;

/** 학생·용도·운영일 출석 기록(REQ-ATT-001). 같은 학생·용도·운영일은 한 행이며, 자동 인증·수동 수정은 DB 한 문장으로 원자적으로 바꾼다. */
public interface AttendanceRepository extends JpaRepository<Attendance, Long> {

    /**
     * 자동 인증(QR·얼굴)으로 출석을 기록한다. 학생·용도·운영일 유니크 제약으로 DB에서 원자적으로 처리한다.
     *
     * - 행이 없으면 출석으로 만든다.
     * - 이미 출석이면 바꾸지 않는다.
     * - 미출석 행은 마지막 수동 수정 뒤에 발생한 인증일 때만 출석으로 바꾼다(DEC-008).
     *   최초 인증 시각과 방식은 가장 이른 값을 유지한다.
     *
     * 호출하는 쪽 트랜잭션에서 로딩한 엔티티를 비우지 않도록 영속성 컨텍스트는 clear하지 않는다.
     * 그래서 이 쿼리 뒤의 상태 확인은 엔티티가 아닌 {@link #findAttendedStatus}로 DB에서 직접 읽는다.
     *
     * @return 출석으로 새로 기록했으면 1, 이미 출석이었거나 수동 수정 이전 인증이라 무시했으면 0
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO attendance (student_id, purpose, operating_day, attended, first_verified_at, method)
            VALUES (:studentId, :purpose, :operatingDay, TRUE, :verifiedAt, :method)
            ON CONFLICT (student_id, purpose, operating_day) DO UPDATE
            SET attended = TRUE,
                first_verified_at = LEAST(attendance.first_verified_at, EXCLUDED.first_verified_at),
                method = CASE
                    WHEN attendance.first_verified_at IS NULL
                        OR EXCLUDED.first_verified_at < attendance.first_verified_at
                    THEN EXCLUDED.method
                    ELSE attendance.method
                END
            WHERE attendance.attended = FALSE
              AND (attendance.manual_updated_at IS NULL
                   OR attendance.manual_updated_at < EXCLUDED.first_verified_at)
            """, nativeQuery = true)
    int markAttended(
            @Param("studentId") Long studentId,
            @Param("purpose") String purpose,
            @Param("operatingDay") LocalDate operatingDay,
            @Param("verifiedAt") Instant verifiedAt,
            @Param("method") String method
    );

    /**
     * 관리자 수동 수정으로 학생을 출석 상태로 바꾼다(REQ-ATT-006). 지금 미출석이거나 행이 없을 때만 바꾼다.
     *
     * 최초 유효 인증 시각은 건드리지 않는다. 자동 인증 없이 수동으로만 출석한 학생은 그 시각이 비어 있다.
     * 인증 방식은 이미 있으면 유지하고 없을 때만 MANUAL로 둔다.
     *
     * @return 출석으로 바꿨으면 1, 이미 출석이라 그대로면 0
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO attendance (student_id, purpose, operating_day, attended, method, manual_updated_at)
            VALUES (:studentId, :purpose, :operatingDay, TRUE, 'MANUAL', :updatedAt)
            ON CONFLICT (student_id, purpose, operating_day) DO UPDATE
            SET attended = TRUE,
                method = COALESCE(attendance.method, 'MANUAL'),
                manual_updated_at = EXCLUDED.manual_updated_at
            WHERE attendance.attended = FALSE
            """, nativeQuery = true)
    int markManuallyAttended(
            @Param("studentId") Long studentId,
            @Param("purpose") String purpose,
            @Param("operatingDay") LocalDate operatingDay,
            @Param("updatedAt") Instant updatedAt
    );

    /**
     * 관리자 수동 수정으로 학생을 미출석 상태로 바꾼다(REQ-ATT-006). 지금 출석 상태일 때만 바꾼다.
     *
     * 행을 지우지 않고 최초 유효 인증 시각과 방식을 남긴다. 수정 시각을 기록해 그 전에 발생한 인증이
     * 늦게 도착해도 다시 출석으로 바뀌지 않게 한다(DEC-008). 출석 행이 없는 학생은 이미 미출석이라 행을 만들지 않는다.
     * 미출석이면 밖에 나가 있다는 표시도 의미가 없으므로 외출 상태도 함께 끈다(CheckUp-Client#413).
     *
     * @return 미출석으로 바꿨으면 1, 이미 미출석이라 그대로면 0
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE attendance
            SET attended = FALSE, outing = FALSE, manual_updated_at = :updatedAt
            WHERE student_id = :studentId AND purpose = :purpose
              AND operating_day = :operatingDay AND attended = TRUE
            """, nativeQuery = true)
    int markManuallyAbsent(
            @Param("studentId") Long studentId,
            @Param("purpose") String purpose,
            @Param("operatingDay") LocalDate operatingDay,
            @Param("updatedAt") Instant updatedAt
    );

    /**
     * 들어옴 화면(QR·얼굴)에서 다시 인식된 외출 중 학생을 복귀로 바꾼다(CheckUp-Client#413).
     * 최초 인증 시각과 방식은 그대로 둔다. 마지막 외출보다 먼저 발생한 인증이 늦게 도착하면 복귀로 보지 않는다.
     *
     * @return 복귀로 바꿨으면 1, 외출 중이 아니거나 외출 전에 발생한 인증이면 0
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE attendance
            SET outing = FALSE, last_returned_at = :at
            WHERE student_id = :studentId AND purpose = :purpose AND operating_day = :operatingDay
              AND attended = TRUE AND outing = TRUE
              AND (last_out_at IS NULL OR last_out_at < :at)
            """, nativeQuery = true)
    int markReturned(
            @Param("studentId") Long studentId,
            @Param("purpose") String purpose,
            @Param("operatingDay") LocalDate operatingDay,
            @Param("at") Instant at
    );

    /**
     * 나감 화면(QR·얼굴)에서 인식된 출석 학생을 외출 중으로 바꾼다(CheckUp-Client#413). 출석 행을 새로 만들지 않는다.
     * 마지막 복귀·수동 수정·최초 인증보다 먼저 발생한 인증이 늦게 도착하면 바꾸지 않는다(DEC-008과 같은 순서 규칙).
     *
     * @return 외출로 바꿨으면 1, 그 밖에는 0
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE attendance
            SET outing = TRUE, last_out_at = :at
            WHERE student_id = :studentId AND purpose = :purpose AND operating_day = :operatingDay
              AND attended = TRUE AND outing = FALSE
              AND (last_returned_at IS NULL OR last_returned_at < :at)
              AND (manual_updated_at IS NULL OR manual_updated_at < :at)
              AND (first_verified_at IS NULL OR first_verified_at < :at)
            """, nativeQuery = true)
    int markOut(
            @Param("studentId") Long studentId,
            @Param("purpose") String purpose,
            @Param("operatingDay") LocalDate operatingDay,
            @Param("at") Instant at
    );

    /**
     * 관리자가 호실 상세에서 출석 학생의 외출·복귀를 직접 바꾼다(CheckUp-Client#413). 출석 상태가 아니면 바꾸지 않는다.
     * 바꾼 시각을 마지막 외출·복귀 시각으로 남겨, 그 전에 발생한 인증이 늦게 도착해도 되돌리지 않게 한다.
     *
     * @return 바꿨으면 1, 이미 같은 상태이거나 출석 상태가 아니면 0
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE attendance
            SET outing = :outing,
                last_out_at = CASE WHEN :outing THEN :at ELSE last_out_at END,
                last_returned_at = CASE WHEN :outing THEN last_returned_at ELSE :at END
            WHERE student_id = :studentId AND purpose = :purpose AND operating_day = :operatingDay
              AND attended = TRUE AND outing <> :outing
            """, nativeQuery = true)
    int setOutingManually(
            @Param("studentId") Long studentId,
            @Param("purpose") String purpose,
            @Param("operatingDay") LocalDate operatingDay,
            @Param("outing") boolean outing,
            @Param("at") Instant at
    );

    /**
     * 주어진 학생들 중 해당 용도·운영일에 출석했고 지금 외출 중인 학생의 id를 읽는다. 호실 명단의 외출 표시에 쓴다.
     */
    @Query("""
            SELECT a.student.id FROM Attendance a
            WHERE a.student.id IN :studentIds AND a.purpose = :purpose
              AND a.operatingDay = :operatingDay AND a.attended = TRUE AND a.outing = TRUE
            """)
    List<Long> findOutingStudentIds(
            @Param("studentIds") Collection<Long> studentIds,
            @Param("purpose") AttendancePurpose purpose,
            @Param("operatingDay") LocalDate operatingDay
    );

    /**
     * 주어진 학생들 중 해당 용도·운영일에 지금 출석 상태인 학생의 id를 읽는다. 호실 명단의 출석 표시에 쓴다.
     * 행이 없거나 미출석(수동 수정 포함)인 학생은 포함하지 않는다.
     */
    @Query("""
            SELECT a.student.id FROM Attendance a
            WHERE a.student.id IN :studentIds AND a.purpose = :purpose
              AND a.operatingDay = :operatingDay AND a.attended = TRUE
            """)
    List<Long> findAttendedStudentIds(
            @Param("studentIds") Collection<Long> studentIds,
            @Param("purpose") AttendancePurpose purpose,
            @Param("operatingDay") LocalDate operatingDay
    );

    /**
     * 호실 번호가 주어진 범위에 있는 호실마다 배정 인원과 해당 용도·운영일의 출석 인원을 한 번에 센다.
     * 관리자 전개도의 층 단위 현황에 쓴다. 호실 번호 오름차순이다.
     *
     * 배정 인원은 호실이 배정된 학생 수라 4명으로 고정하지 않는다(REQ-UI-001). 호실이 없는 학생은 세지 않는다.
     * 출석 행이 없거나 미출석(수동 수정 포함)인 학생은 배정 인원에만 들어간다.
     * 학생·용도·운영일마다 출석 행이 하나라 학생이 두 번 세어지지 않는다. 외출 인원은 출석 인원 안에 포함된다.
     */
    @Query("""
            SELECT s.dormitoryRoom AS dormitoryRoom, COUNT(s) AS assigned, COUNT(a) AS attended,
                   COALESCE(SUM(CASE WHEN a.outing = TRUE THEN 1 ELSE 0 END), 0) AS outing
            FROM Student s
            LEFT JOIN Attendance a
              ON a.student = s AND a.purpose = :purpose
             AND a.operatingDay = :operatingDay AND a.attended = TRUE
            WHERE s.dormitoryRoom BETWEEN :firstRoom AND :lastRoom
            GROUP BY s.dormitoryRoom
            ORDER BY s.dormitoryRoom
            """)
    List<RoomAttendanceCount> countByRoom(
            @Param("firstRoom") int firstRoom,
            @Param("lastRoom") int lastRoom,
            @Param("purpose") AttendancePurpose purpose,
            @Param("operatingDay") LocalDate operatingDay
    );

    /**
     * 한 층의 학생 이름과 해당 용도·운영일의 현재 출석 여부를 단일 쿼리로 읽는다.
     * 호실 상세처럼 DataGSM 학생 id가 있는 학생만 포함하고, 로그인 계정 유무는 제한하지 않는다.
     * 출석 행이 없거나 수동 미출석이면 false다. 이름 정렬은 DB collation 대신 호출부에서 한다.
     */
    @Query("""
            SELECT new com.checkup.checkup.domain.attendance.repository.FloorStudentAttendance(
                s.id, s.dormitoryRoom, s.datagsmStudentId, s.name, s.classNumber,
                s.studentNumber, COALESCE(a.attended, FALSE),
                CASE WHEN a.attended = TRUE AND a.outing = TRUE THEN TRUE ELSE FALSE END)
            FROM Student s
            LEFT JOIN Attendance a
              ON a.student = s AND a.purpose = :purpose AND a.operatingDay = :operatingDay
            WHERE s.dormitoryRoom BETWEEN :firstRoom AND :lastRoom
              AND s.datagsmStudentId IS NOT NULL
            """)
    List<FloorStudentAttendance> findFloorStudents(
            @Param("firstRoom") int firstRoom,
            @Param("lastRoom") int lastRoom,
            @Param("purpose") AttendancePurpose purpose,
            @Param("operatingDay") LocalDate operatingDay
    );

    /**
     * 학생·용도·운영일의 현재 출석 여부만 DB에서 읽는다. 영속성 컨텍스트에 캐시된 엔티티를 거치지 않는다.
     */
    @Query("""
            SELECT a.attended FROM Attendance a
            WHERE a.student.id = :studentId AND a.purpose = :purpose AND a.operatingDay = :operatingDay
            """)
    Optional<Boolean> findAttendedStatus(
            @Param("studentId") Long studentId,
            @Param("purpose") AttendancePurpose purpose,
            @Param("operatingDay") LocalDate operatingDay
    );

    /**
     * 학생·용도·운영일의 현재 출석·외출 상태를 DB에서 직접 읽는다. 나감 인증을 기록하지 못한 이유를 가를 때 쓴다.
     */
    @Query("""
            SELECT new com.checkup.checkup.domain.attendance.repository.AttendanceState(a.attended, a.outing)
            FROM Attendance a
            WHERE a.student.id = :studentId AND a.purpose = :purpose AND a.operatingDay = :operatingDay
            """)
    Optional<AttendanceState> findState(
            @Param("studentId") Long studentId,
            @Param("purpose") AttendancePurpose purpose,
            @Param("operatingDay") LocalDate operatingDay
    );

    /**
     * 주어진 운영일 전의 출석 행을 용도와 상관없이 한 번에 지운다. 08:00 KST 당일 기록 폐기에 쓴다(REQ-ATT-007).
     * 주어진 운영일의 행은 남긴다.
     *
     * @return 지운 행 수
     */
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM Attendance a WHERE a.operatingDay < :operatingDay")
    int deleteByOperatingDayBefore(@Param("operatingDay") LocalDate operatingDay);

    /**
     * 학생의 해당 운영일 출석 행을 모두 읽는다. 용도마다 하나라 많아야 두 개다. 학생 본인의 오늘 출석 조회에 쓴다.
     */
    List<Attendance> findAllByStudentIdAndOperatingDay(Long studentId, LocalDate operatingDay);
}
