package com.checkup.checkup.domain.attendance.entity;

/**
 * 관리자 QR·얼굴 화면의 방향(CheckUp-Client#413).
 *
 * 얼굴 인식은 계속 인식하므로 같은 카메라로 들어옴과 나감을 번갈아 판정하면 문 앞에 서 있기만 해도 상태가 뒤집힌다.
 * 그래서 나감은 따로 켠 화면에서만 체크한다.
 */
public enum AttendanceDirection {

    /** 들어옴. 출석을 기록하고, 외출 중이면 복귀로 바꾼다. */
    ENTRY,

    /** 나감. 이미 출석한 학생을 외출 중으로 바꾼다. 출석을 새로 만들지 않는다. */
    EXIT
}
