package com.checkup.checkup.domain.attendance.entity;

/**
 * 나감 화면(QR·얼굴)의 인증을 외출로 기록한 결과(CheckUp-Client#413).
 */
public enum OutingRecordResult {

    /** 출석 상태인 학생을 새로 외출 중으로 바꿨다. */
    OUT,

    /** 이미 외출 중이라 바꾸지 않았다. */
    ALREADY_OUT,

    /** 오늘 출석하지 않은 학생이라 외출로 바꾸지 않았다. 출석을 새로 만들지 않는다. */
    NOT_ATTENDED,

    /** 마지막 복귀·외출 처리보다 먼저 발생한 인증이 늦게 도착해 무시했다. */
    SUPERSEDED,

    /** 오늘이 아닌 운영일에 발생한 인증이라 기록하지 않았다(REQ-ATT-007). */
    STALE,

    /** 인증 시각이 서버 현재 시각보다 허용 오차 이상 늦어 기록하지 않았다(기기 시계 오차). */
    FUTURE
}
