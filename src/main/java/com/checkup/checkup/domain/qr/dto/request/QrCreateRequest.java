package com.checkup.checkup.domain.qr.dto.request;

import com.checkup.checkup.domain.attendance.entity.AttendanceDirection;
import com.checkup.checkup.domain.attendance.entity.AttendancePurpose;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * QR 세션 생성 요청.
 *
 * @param purpose   출석 용도
 * @param direction 들어옴(ENTRY, 기본) 또는 나감(EXIT). 나감 QR은 이미 출석한 학생을 외출 중으로만 바꾼다(CheckUp-Client#413)
 */
public record QrCreateRequest(
        @Schema(description = "출석 용도. DORMITORY(기숙사 입소) 또는 STUDY_ROOM(자습실)", example = "DORMITORY") @NotNull AttendancePurpose purpose,
        @Schema(description = "ENTRY(들어옴: 출석·복귀, 기본) 또는 EXIT(나감: 외출 체크)", example = "ENTRY") AttendanceDirection direction
) {

    /** 방향이 없으면 들어옴이다. */
    public AttendanceDirection directionOrDefault() {
        return direction == null ? AttendanceDirection.ENTRY : direction;
    }
}
