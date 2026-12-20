package com.checkup.checkup.domain.qr.repository;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

import com.checkup.checkup.domain.attendance.entity.AttendanceDirection;
import com.checkup.checkup.domain.attendance.entity.AttendancePurpose;
import com.checkup.checkup.domain.qr.entity.QrSession;
import com.checkup.checkup.domain.qr.entity.QrToken;

import lombok.RequiredArgsConstructor;

/**
 * QR 세션·토큰을 Redis에 저장한다. 모든 키는 TTL로 스스로 사라진다.
 *
 * - {@code qr:session:{id}}: 세션 해시
 * - {@code qr:token:{token}}: 토큰 해시(세션 ID, 만료 시각)
 * - {@code qr:admin:{adminId}}: 관리자가 만든 세션 ID 집합
 * - {@code qr:purpose:{purpose}}: 용도별 세션 ID와 lease 만료 시각(epoch ms)의 정렬 집합. 학생에게 지금 출석을 받는지 알려 줄 때 쓴다
 * - {@code qr:purpose:{purpose}:EXIT}: 나감(외출 체크) 세션의 같은 집합. 출석을 받는 중으로 세지 않는다
 *
 * 키가 TTL보다 먼저 사라지면 세션은 종료된 것으로, 토큰은 발급하지 않은 것으로 판정되므로
 * Redis는 메모리 축출이 없는 {@code maxmemory-policy noeviction}으로 운영한다.
 */
@Repository
@RequiredArgsConstructor
public class QrSessionRepository {

    private static final String SESSION_KEY = "qr:session:";
    private static final String TOKEN_KEY = "qr:token:";
    private static final String ADMIN_KEY = "qr:admin:";
    private static final String PURPOSE_KEY = "qr:purpose:";

    private static final RedisScript<Long> SAVE_IF_PRESENT = new DefaultRedisScript<>("""
            if redis.call('EXISTS', KEYS[1]) == 0 then
                return 0
            end
            for i = 4, #ARGV, 2 do
                redis.call('HSET', KEYS[1], ARGV[i], ARGV[i + 1])
            end
            redis.call('PEXPIRE', KEYS[1], ARGV[1])
            redis.call('SADD', KEYS[2], ARGV[2])
            redis.call('PEXPIRE', KEYS[2], ARGV[1])
            redis.call('ZREMRANGEBYSCORE', KEYS[3], '-inf', '(' .. (tonumber(ARGV[3]) - tonumber(ARGV[1])))
            redis.call('ZADD', KEYS[3], ARGV[3], ARGV[2])
            redis.call('PEXPIRE', KEYS[3], ARGV[1])
            return 1
            """, Long.class);

    /** 토큰 해시와 그 토큰이 가리키는 세션 해시를 Redis 한 번에 읽는다. 토큰이 없으면 둘 다 빈 목록이다. */
    private static final RedisScript<List> FIND_TOKEN_WITH_SESSION = new DefaultRedisScript<>("""
            local token = redis.call('HGETALL', KEYS[1])
            local sessionId
            for i = 1, #token, 2 do
                if token[i] == 'sessionId' then
                    sessionId = token[i + 1]
                end
            end
            if not sessionId then
                return {token, {}}
            end
            return {token, redis.call('HGETALL', ARGV[1] .. sessionId)}
            """, List.class);

    /**
     * 토큰과 그 토큰의 세션을 함께 읽은 결과.
     *
     * @param token   토큰. 없으면 비어 있다
     * @param session 토큰이 가리키는 세션. 토큰이 없거나 세션 키가 이미 사라졌으면 비어 있다
     */
    public record TokenLookup(Optional<QrToken> token, Optional<QrSession> session) {
    }

    private final StringRedisTemplate redisTemplate;

    /**
     * 세션을 저장하고 관리자별 세션 집합에 추가한다.
     *
     * @param ttl 세션 키가 Redis에 남는 시간
     */
    public void save(QrSession session, Duration ttl) {
        String key = SESSION_KEY + session.id();
        redisTemplate.opsForHash().putAll(key, fields(session));
        redisTemplate.expire(key, ttl);

        String adminKey = ADMIN_KEY + session.adminId();
        redisTemplate.opsForSet().add(adminKey, session.id());
        redisTemplate.expire(adminKey, ttl);

        String purposeKey = purposeKey(session);
        redisTemplate.opsForZSet().add(purposeKey, session.id(), session.leaseExpiresAt().toEpochMilli());
        redisTemplate.expire(purposeKey, ttl);
    }

    /**
     * 세션 키가 아직 있을 때만 저장한다. 확인과 저장을 Redis에서 한 번에 처리해,
     * heartbeat 도중 close된 세션이 다시 살아나지 않게 한다.
     *
     * @param ttl 세션 키가 Redis에 남는 시간
     * @return 저장했으면 true, 세션이 이미 없어 저장하지 않았으면 false
     */
    public boolean saveIfPresent(QrSession session, Duration ttl) {
        Map<String, String> fields = fields(session);
        List<String> args = new ArrayList<>();
        args.add(String.valueOf(ttl.toMillis()));
        args.add(session.id());
        args.add(String.valueOf(session.leaseExpiresAt().toEpochMilli()));
        fields.forEach((field, value) -> {
            args.add(field);
            args.add(value);
        });
        Long saved = redisTemplate.execute(
                SAVE_IF_PRESENT,
                List.of(SESSION_KEY + session.id(), ADMIN_KEY + session.adminId(), purposeKey(session)),
                args.toArray()
        );
        return Long.valueOf(1).equals(saved);
    }

    /**
     * 세션을 조회한다.
     */
    public Optional<QrSession> findById(String id) {
        return toSession(id, redisTemplate.opsForHash().entries(SESSION_KEY + id));
    }

    private static Optional<QrSession> toSession(String id, Map<?, ?> hash) {
        if (hash.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new QrSession(
                id,
                Long.valueOf((String) hash.get("adminId")),
                AttendancePurpose.valueOf((String) hash.get("purpose")),
                LocalDate.parse((String) hash.get("operatingDay")),
                (String) hash.get("token"),
                Instant.ofEpochMilli(Long.parseLong((String) hash.get("tokenExpiresAt"))),
                Instant.ofEpochMilli(Long.parseLong((String) hash.get("leaseExpiresAt"))),
                hash.get("direction") == null
                        ? AttendanceDirection.ENTRY
                        : AttendanceDirection.valueOf((String) hash.get("direction"))
        ));
    }

    /**
     * 학생에게 지금 출석을 받는지 알려 줄 용도별 집합 키. 나감 세션은 출석을 받지 않으므로 따로 둔다(CheckUp-Client#413).
     */
    private static String purposeKey(QrSession session) {
        return session.direction() == AttendanceDirection.EXIT
                ? PURPOSE_KEY + session.purpose() + ":EXIT"
                : PURPOSE_KEY + session.purpose();
    }

    private static Map<String, String> fields(QrSession session) {
        return Map.of(
                "direction", session.direction().name(),
                "adminId", session.adminId().toString(),
                "purpose", session.purpose().name(),
                "operatingDay", session.operatingDay().toString(),
                "token", session.token(),
                "tokenExpiresAt", String.valueOf(session.tokenExpiresAt().toEpochMilli()),
                "leaseExpiresAt", String.valueOf(session.leaseExpiresAt().toEpochMilli())
        );
    }

    /**
     * 세션을 삭제하고 관리자별 세션 집합에서 뺀다. 발급된 토큰은 세션이 없으면 쓸 수 없다.
     */
    public void delete(QrSession session) {
        redisTemplate.delete(SESSION_KEY + session.id());
        redisTemplate.opsForSet().remove(ADMIN_KEY + session.adminId(), session.id());
        redisTemplate.opsForZSet().remove(purposeKey(session), session.id());
    }

    /**
     * 주어진 시각에 lease가 남은 그 용도의 세션이 하나라도 있는지 확인한다.
     * 어느 관리자의 세션인지는 보지 않는다. 종료한 세션은 집합에서 빠지고, lease가 지난 세션은 점수로 걸러진다.
     */
    public boolean existsActiveByPurpose(AttendancePurpose purpose, Instant now) {
        Long count = redisTemplate.opsForZSet().count(
                PURPOSE_KEY + purpose, now.toEpochMilli() + 1, Double.POSITIVE_INFINITY);
        return count != null && count > 0;
    }

    /**
     * 관리자가 만든 세션 ID를 조회한다. 이미 만료된 세션 ID가 섞여 있을 수 있다.
     */
    public Set<String> findSessionIdsByAdmin(Long adminId) {
        Set<String> ids = redisTemplate.opsForSet().members(ADMIN_KEY + adminId);
        return ids == null ? Set.of() : ids;
    }

    /**
     * 토큰을 저장한다.
     *
     * @param ttl 토큰 키가 Redis에 남는 시간
     */
    public void saveToken(QrToken token, Duration ttl) {
        String key = TOKEN_KEY + token.token();
        redisTemplate.opsForHash().putAll(key, Map.of(
                "sessionId", token.sessionId(),
                "expiresAt", String.valueOf(token.expiresAt().toEpochMilli())
        ));
        redisTemplate.expire(key, ttl);
    }

    /**
     * 토큰을 조회한다.
     */
    public Optional<QrToken> findToken(String token) {
        return toToken(token, redisTemplate.opsForHash().entries(TOKEN_KEY + token));
    }

    /**
     * 토큰과 그 토큰의 세션을 Redis 한 번(Lua)으로 읽는다. QR 스캔이 토큰 조회와 세션 조회를 차례로 왕복하지 않게 한다(#211).
     * 두 키는 한 스크립트 안에서 읽으므로 그 사이에 세션이 바뀌어 어긋난 값을 보지 않는다.
     */
    public TokenLookup findTokenWithSession(String token) {
        List<?> result = redisTemplate.execute(FIND_TOKEN_WITH_SESSION, List.of(TOKEN_KEY + token), SESSION_KEY);
        if (result == null || result.size() != 2) {
            return new TokenLookup(Optional.empty(), Optional.empty());
        }
        Optional<QrToken> qrToken = toToken(token, toHash(result.get(0)));
        Optional<QrSession> session = qrToken.flatMap(found -> toSession(found.sessionId(), toHash(result.get(1))));
        return new TokenLookup(qrToken, session);
    }

    private static Map<String, String> toHash(Object flat) {
        Map<String, String> hash = new java.util.HashMap<>();
        if (flat instanceof List<?> values) {
            for (int i = 0; i + 1 < values.size(); i += 2) {
                hash.put((String) values.get(i), (String) values.get(i + 1));
            }
        }
        return hash;
    }

    private static Optional<QrToken> toToken(String token, Map<?, ?> hash) {
        if (hash.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new QrToken(
                token,
                (String) hash.get("sessionId"),
                Instant.ofEpochMilli(Long.parseLong((String) hash.get("expiresAt")))
        ));
    }
}
