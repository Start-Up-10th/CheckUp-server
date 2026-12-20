package com.checkup.checkup.domain.attendance.repository;

/** 층 전체 명단을 추가 엔티티 조회 없이 읽는 학생별 출석 결과. studentId는 정렬에 쓰는 내부 DB id다. outing은 출석했고 지금 외출 중인지다. */
public record FloorStudentAttendance(
        Long studentId,
        int dormitoryRoom,
        Long datagsmStudentId,
        String studentName,
        int studentClass,
        int studentNumber,
        boolean attended,
        boolean outing
) {

    /** 외출 상태가 없는 기록(지난 운영일 요약 등). 외출은 당일에만 보관하므로 false다. */
    public FloorStudentAttendance(Long studentId, int dormitoryRoom, Long datagsmStudentId, String studentName,
                                  int studentClass, int studentNumber, boolean attended) {
        this(studentId, dormitoryRoom, datagsmStudentId, studentName, studentClass, studentNumber, attended, false);
    }
}
