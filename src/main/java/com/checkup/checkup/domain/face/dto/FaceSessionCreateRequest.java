package com.checkup.checkup.domain.face.dto;

import com.checkup.checkup.domain.attendance.entity.AttendanceDirection;
import com.checkup.checkup.domain.attendance.entity.AttendancePurpose;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** 관리자 얼굴 인식 세션 생성 요청. */
public record FaceSessionCreateRequest(
        @Schema(description = "출석 용도. DORMITORY(기숙사 입소) 또는 STUDY_ROOM(자습실)", example = "DORMITORY")
        @NotNull AttendancePurpose purpose,
        @Schema(description = "카메라가 맡은 층. 3, 4, 5 중 하나. 없거나 다른 값이면 400 INVALID_FLOOR", example = "4")
        Integer floor,
        @Schema(description = "ENTRY(들어옴: 출석·복귀, 기본) 또는 EXIT(나감: 이미 출석한 학생을 외출 중으로만 바꿈)", example = "ENTRY")
        AttendanceDirection direction
) {

    /** 방향이 없으면 들어옴이다. */
    public AttendanceDirection directionOrDefault() {
        return direction == null ? AttendanceDirection.ENTRY : direction;
    }
}
