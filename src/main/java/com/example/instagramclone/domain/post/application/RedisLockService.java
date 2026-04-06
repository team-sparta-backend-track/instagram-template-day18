package com.example.instagramclone.domain.post.application;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript; // TODO 구현 시 사용
import org.springframework.stereotype.Service;

import java.util.List;        // TODO 구현 시 사용
import java.util.concurrent.TimeUnit; // TODO 구현 시 사용

/**
 * [Day 18 Step 3] Redis SET NX EX를 이용한 분산 락 직접 구현.
 *
 * <p><b>왜 분산 락이 필요한가?</b><br>
 * JPA {@code @Lock(PESSIMISTIC_WRITE)}는 DB 내부에서 행(row)을 잠근다.
 * 서버가 여러 대라도 DB는 하나이므로 기술적으로는 동작하지만,
 * 락 경합이 DB 부하로 직결되고, DB를 샤딩/분산하는 순간 재설계가 필요해진다.
 * Redis에 <b>글로벌 키</b> 하나를 두면 서버 대수와 무관하게 "한 번에 한 요청만" 처리할 수 있다.
 *
 * <p><b>핵심 원리 — SET NX EX</b><br>
 * <pre>
 *   SET lock:like:1  "uuid값"  NX  EX 3
 *   │                          │   └─ 3초 뒤 자동 만료 (프로세스 죽어도 락 해제)
 *   │                          └──── NX: 키가 없을 때만 SET (= 락 획득)
 *   └── 키가 이미 있으면 SET 실패 → 락 획득 실패
 * </pre>
 *
 * <p><b>Lua 스크립트로 락 해제하는 이유</b><br>
 * GET(내 값인지 확인) → DEL(삭제)을 별개 명령어로 보내면 그 사이에 락이 만료되어
 * 다른 서버가 새 락을 가져갈 수 있다. Lua 스크립트는 Redis에서 <b>원자적으로</b>
 * 실행되므로 이 경쟁 조건을 막아 준다.
 *
 * <p><b>키 네이밍 관례</b>
 * <pre>
 *   cache:profile:{id}   ← Day 17 캐시 키
 *   lock:like:{postId}   ← Day 18 락 키  (prefix로 목적을 구분)
 * </pre>
 *
 * @see PostLikeService#toggleLikeWithRedisLock(Long, Long)
 */
// 아래 import들은 TODO 구현 시 사용하므로 미사용 경고를 억제합니다.
@SuppressWarnings("unused")
@Service
@RequiredArgsConstructor
public class RedisLockService {

    private final StringRedisTemplate redisTemplate;

    /**
     * 락 획득 시도.
     *
     * <p>Redis에 {@code SET key value NX EX timeoutSeconds} 명령을 보낸다.
     * 키가 없으면 세팅(락 획득)하고 {@code true}를 반환한다.
     * 이미 키가 있으면 세팅하지 않고(락 획득 실패) {@code false}를 반환한다.
     *
     * @param key            락 키 (예: {@code "lock:like:1"})
     * @param value          락 소유자 식별값 — UUID를 사용해 서버마다 고유하게 만든다
     * @param timeoutSeconds 락 자동 만료 시간 (초)
     * @return {@code true}: 락 획득 성공 / {@code false}: 이미 다른 요청이 락을 보유 중
     */
    public boolean tryLock(String key, String value, long timeoutSeconds) {
        // TODO Day 18 Step 3: 아래 한 줄을 완성하세요.
        //
        //  힌트: redisTemplate.opsForValue().setIfAbsent(key, value, timeoutSeconds, TimeUnit.SECONDS)
        //        → SET key value NX EX timeoutSeconds 와 동일
        //        → 성공하면 Boolean.TRUE, 실패(이미 존재)하면 Boolean.FALSE 또는 null 반환
        //
        //  주의: null 체크를 위해 Boolean.TRUE.equals(...)으로 감싸는 것이 안전하다.
        //
        // ↓↓↓ 여기에 코드를 작성하세요 ↓↓↓

        return false; // 임시 반환값 — 구현 후 이 줄을 교체하세요
    }

    /**
     * 락 해제 (Lua 스크립트로 원자적 처리).
     *
     * <p>본인이 건 락인지 {@code value}(UUID)를 먼저 확인한 후 삭제한다.
     * 만약 락이 이미 만료되어 다른 서버가 새 락을 가져갔다면 삭제하지 않는다.
     *
     * <p>Lua 스크립트 (Redis에서 원자적으로 실행):
     * <pre>
     *   if redis.call('get', KEYS[1]) == ARGV[1] then
     *       return redis.call('del', KEYS[1])  -- 본인 락 → 삭제
     *   else
     *       return 0                            -- 남의 락 → 건드리지 않음
     *   end
     * </pre>
     *
     * @param key   락 키
     * @param value 락 획득 시 저장했던 UUID (본인 확인용)
     */
    public void releaseLock(String key, String value) {
        // TODO Day 18 Step 3: Lua 스크립트로 원자적 락 해제를 구현하세요.
        //
        //  Lua 스크립트 문자열:
        //    "if redis.call('get', KEYS[1]) == ARGV[1] then " +
        //    "    return redis.call('del', KEYS[1]) " +
        //    "else return 0 end"
        //
        //  실행 방법:
        //    redisTemplate.execute(
        //        new DefaultRedisScript<>(script, Long.class),
        //        List.of(key),   ← KEYS[1]
        //        value           ← ARGV[1]
        //    );
        //
        // ↓↓↓ 여기에 코드를 작성하세요 ↓↓↓
    }
}
