package com.checkup.checkup.domain.attendance.repository;

/** 해당 용도·운영일에 출석 상태인 학생 id와 지금 외출 중인지 여부(CheckUp-Client#413). */
public record AttendedStudent(Long studentId, boolean outing) {
}
