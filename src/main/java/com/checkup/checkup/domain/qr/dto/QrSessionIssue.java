package com.checkup.checkup.domain.qr.dto;

import java.time.Instant;

import com.checkup.checkup.domain.attendance.entity.AttendanceDirection;
import com.checkup.checkup.domain.attendance.entity.AttendancePurpose;
import com.checkup.checkup.domain.qr.entity.QrSession;

/**
 * 관리자 QR 화면에 내려줄 현재 세션 상태.
 *
 * @param sessionId       세션 ID
 * @param purpose         출석 용도
 * @param token           현재 표시할 토큰
 * @param tokenExpiresAt  현재 토큰의 만료 시각
 * @param leaseExpiresAt  다음 heartbeat가 없으면 세션이 끝나는 시각
 * @param serverTime      응답 시점의 서버 시각
 * @param direction       들어옴 또는 나감
 */
public record QrSessionIssue(
        String sessionId,
        AttendancePurpose purpose,
        String token,
        Instant tokenExpiresAt,
        Instant leaseExpiresAt,
        Instant serverTime,
        AttendanceDirection direction
) {

    /** 들어옴 세션. */
    public QrSessionIssue(String sessionId, AttendancePurpose purpose, String token, Instant tokenExpiresAt,
                          Instant leaseExpiresAt, Instant serverTime) {
        this(sessionId, purpose, token, tokenExpiresAt, leaseExpiresAt, serverTime, AttendanceDirection.ENTRY);
    }

    public static QrSessionIssue of(QrSession session, Instant serverTime) {
        return new QrSessionIssue(
                session.id(),
                session.purpose(),
                session.token(),
                session.tokenExpiresAt(),
                session.leaseExpiresAt(),
                serverTime,
                session.direction()
        );
    }
}
