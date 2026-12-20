package com.checkup.checkup.domain.room.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * 관리자 호실 외출·복귀 저장 요청(CheckUp-Client#413). 호실과 용도는 경로와 쿼리로 받는다.
 *
 * @param students 저장할 학생별 외출 상태. 출석 상태가 아닌 학생은 바뀌지 않는다
 */
public record RoomOutingRequest(
        @Schema(description = "저장할 학생별 외출 상태(1~50명). 출석 상태가 아닌 학생은 바뀌지 않는다") @NotEmpty @Size(max = 50) @Valid List<Item> students
) {

    /**
     * 학생 한 명의 외출 상태.
     *
     * @param studentId DataGSM 학생 id. 호실 명단 응답의 {@code student_id}다
     * @param outing    외출이면 true, 복귀면 false
     */
    public record Item(
            @Schema(description = "DataGSM 학생 id. 호실 명단 응답의 student_id다", example = "1") @NotNull Long studentId,
            @Schema(description = "외출이면 true, 복귀면 false", example = "true") @NotNull Boolean outing
    ) {
    }
}
