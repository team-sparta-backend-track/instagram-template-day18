package com.example.instagramclone.domain.post.application;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * [Day 18 Step 3] Redis SET NX EX를 이용한 분산 락 직접 구현.
 *
 * 키 네이밍 관례 (prefix로 목적 구분):
 *   cache:profile:{id}   ← Day 17 캐시 키
 *   lock:like:{postId}   ← Day 18 락 키
 */
@Service
@RequiredArgsConstructor
public class RedisLockService {

    private final StringRedisTemplate redisTemplate;

    /**
     * 락 획득 시도.
     * Redis에 SET key value NX EX timeoutSeconds 명령을 보낸다.
     * 키가 없으면 세팅 성공(락 획득) → true
     * 키가 이미 있으면 세팅 생략(락 획득 실패) → false
     */
    public boolean tryLock(String key, String value, long timeoutSeconds) {
        // setIfAbsent = SET key value NX EX timeoutSeconds
        // 키가 없을 때만(NX) 값을 세팅하고 만료 시간(EX)을 설정한다.
        // 세팅 성공 시 Boolean.TRUE, 실패(이미 존재) 시 Boolean.FALSE 또는 null 반환
        // Boolean.TRUE.equals(...)로 null-safe 처리한다.
        return Boolean.TRUE.equals(
                redisTemplate.opsForValue()
                        .setIfAbsent(key, value, timeoutSeconds, TimeUnit.SECONDS)
        );
    }

    /**
     * 락 해제 (Lua 스크립트로 원자적 처리).
     * 본인이 건 락인지 value(UUID)를 먼저 확인한 후 삭제한다.
     * 락이 이미 만료되어 다른 서버가 새 락을 가져간 경우에는 삭제하지 않는다.
     */
    public void releaseLock(String key, String value) {
        // GET + DEL을 별개 명령어로 보내면 비원자적이다.
        // Lua 스크립트는 Redis 서버에서 단일 명령처럼 원자적으로 실행된다.
        String script = """
                if redis.call('get', KEYS[1]) == ARGV[1] then
                    return redis.call('del', KEYS[1])
                else
                    return 0
                end
                """;

        // 반환값: del은 삭제된 키 개수(0 또는 1), else 분기는 0
        // Spring Data Redis는 Redis 정수 응답을 Long으로 역직렬화 → resultType을 Long으로
        redisTemplate.execute(
                new DefaultRedisScript<>(script, Long.class),
                List.of(key),   // KEYS[1]에 대응
                value           // ARGV[1]에 대응
        );
    }
}