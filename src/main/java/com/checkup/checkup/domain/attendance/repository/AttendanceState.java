package com.checkup.checkup.domain.attendance.repository;

/** 학생·용도·운영일 출석 행의 현재 출석·외출 상태(CheckUp-Client#413). */
public record AttendanceState(boolean attended, boolean outing) {
}
