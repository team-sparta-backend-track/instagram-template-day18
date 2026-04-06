package com.example.instagramclone.domain.post.application;

import com.example.instagramclone.core.exception.LockAcquisitionException;
import com.example.instagramclone.core.exception.PostErrorCode;
import com.example.instagramclone.core.exception.PostException;
import com.example.instagramclone.domain.member.application.MemberService;
import com.example.instagramclone.domain.member.domain.Member;
import com.example.instagramclone.domain.post.api.LikeStatusResponse;
import com.example.instagramclone.domain.post.domain.Post;
import com.example.instagramclone.domain.post.domain.PostLike;
import com.example.instagramclone.domain.post.domain.PostLikeRepository;
import com.example.instagramclone.domain.post.domain.PostRepository;
import lombok.RequiredArgsConstructor;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.concurrent.TimeUnit;


/**
 * [Day 12 Step 2~3] 좋아요 토글 API.
 *
 * <ul>
 *   <li>Step 2: PostLike Insert/Delete 분기</li>
 *   <li>Step 3: Post.likeCount 비정규화 (+1 / -1). 응답 likeCount는 COUNT(*) 대신 post.likeCount 사용.</li>
 * </ul>
 *
 * <p><b>[Day 18] 오늘 수업에서 이 파일에 추가할 내용</b>
 * <pre>
 *   Step 2 — toggleLike() 안의 findById → findByIdWithLock 으로 교체 (비관적 락)
 *   Step 3 — toggleLikeWithRedisLock() 메서드 구현 (Redis SET NX EX 직접)
 *   Step 4 — toggleLike() 를 Redisson 버전으로 교체
 * </pre>
 */
@Service
@RequiredArgsConstructor
public class PostLikeService {

    private final PostLikeRepository postLikeRepository;
    private final PostRepository postRepository;
    private final MemberService memberService;
    private final RedisLockService redisLockService;

    private final RedissonClient redissonClient;

    // =========================================================================
    // [현재 코드 — Day 12] 좋아요 토글 (락 없음 → Race Condition 발생 가능)
    // =========================================================================

    /**
     * 좋아요 토글: 이미 누른 상태면 취소, 아니면 추가.
     * 비정규화 likeCount는 삭제/저장과 같은 트랜잭션에서 -1 / +1 (응답·피드에서 COUNT 생략).
     *
     * <p><b>[Day 18 Step 2]</b> 동시 요청에서 likeCount가 유실되는 문제를 확인하고,
     * {@code findById} → {@code findByIdWithLock} 으로 교체해 비관적 락을 적용한다.
     *
     * <pre>
     *   // TODO Day 18 Step 2: 아래 한 줄을 교체하세요.
     *   //   변경 전: postRepository.findById(postId)
     *   //   변경 후: postRepository.findByIdWithLock(postId)
     * </pre>
     */
    @Transactional
    public LikeStatusResponse toggleLike(Long loginMemberId, Long postId) {

        // TODO Day 18 Step 2: findById → findByIdWithLock 으로 교체 (비관적 락 적용)
        Post post = postRepository.findByIdWithLock(postId)
                .orElseThrow(() -> new PostException(PostErrorCode.POST_NOT_FOUND));

        Member member = memberService.getReferenceById(loginMemberId);
        boolean alreadyLiked = postLikeRepository.existsByMemberAndPost(member, post);

        if (alreadyLiked) {
            postLikeRepository.deleteByMemberAndPost(member, post);
            post.changeLikeCountBy(-1);
            return new LikeStatusResponse(false, post.getLikeCount());
        }
        PostLike postLike = PostLike.create(member, post);
        postLikeRepository.save(postLike);
        post.changeLikeCountBy(1);
        return new LikeStatusResponse(true, post.getLikeCount());
    }

    // =========================================================================
    // [Day 18 Step 3] Redis SET NX EX 직접 구현 버전
    // =========================================================================

    /**
     * 좋아요 토글 — Redis 분산 락 직접 구현 버전 (Day 18 Step 3).
     * <p>
     * 락 설계:
     * 락 키: "lock:like:{postId}" — 게시물 단위로 잠근다
     * 락 값: UUID               — 어느 서버가 락을 잡고 있는지 식별
     * 타임아웃: 3초              — 서버가 죽어도 3초 후 자동 해제
     */
    @Transactional
    public LikeStatusResponse toggleLikeWithRedisLock(Long loginMemberId, Long postId) {

        // ── 1. 락 키·값 준비 ─────────────────────────────────────────────────
        // 키: 게시물 ID 단위 → 서로 다른 게시물은 서로의 락에 영향을 주지 않는다.
        // 값: UUID → 여러 서버 중 어느 서버가 이 락을 잡고 있는지 구별한다.
        String lockKey = "lock:like:" + postId;
        String lockValue = UUID.randomUUID().toString();

        // ── 2. 락 획득 시도 ───────────────────────────────────────────────────
        // SET lockKey lockValue NX EX 3
        // → 키가 없으면 세팅 성공(true), 이미 있으면 실패(false)
        // → 실패하면 대기 없이 즉시 예외 (fail-fast) → 클라이언트에 409 반환
        if (!redisLockService.tryLock(lockKey, lockValue, 3)) {
            throw new LockAcquisitionException("잠시 후 다시 시도해 주세요.");
        }

        // ── 3. 비즈니스 로직 (try-finally로 락 해제 보장) ────────────────────
        try {
            // Redis 락이 직렬화 지점이므로 findById만으로 충분하다.
            // findByIdWithLock(DB 비관적 락)을 함께 걸면 이중 잠금이 된다.
            Post post = postRepository.findById(postId)
                    .orElseThrow(() -> new PostException(PostErrorCode.POST_NOT_FOUND));

            Member member = memberService.getReferenceById(loginMemberId);
            boolean alreadyLiked = postLikeRepository.existsByMemberAndPost(member, post);

            if (alreadyLiked) {
                postLikeRepository.deleteByMemberAndPost(member, post);
                post.changeLikeCountBy(-1);
                return new LikeStatusResponse(false, post.getLikeCount());
            }

            postLikeRepository.save(PostLike.create(member, post));
            post.changeLikeCountBy(1);
            return new LikeStatusResponse(true, post.getLikeCount());

        } finally {
            // 예외가 발생해도 반드시 락을 해제한다.
            // Lua 스크립트로 본인 락인지 확인 후 삭제
            // → 다른 서버의 락을 실수로 지우지 않는다.
            redisLockService.releaseLock(lockKey, lockValue);
        }
    }
    // =========================================================================
    // [Day 18 Step 4] Redisson 버전 — build.gradle 주석 해제 후 활성화
    // =========================================================================

    /**
     * [Day 18 Step 4] Redisson RLock을 사용한 좋아요 토글.
     *
     * <p>Step 3 직접 구현의 불편함:
     * <ul>
     *   <li>Lua 스크립트를 직접 관리해야 한다</li>
     *   <li>{@code tryLock} 재시도 로직이 없다</li>
     *   <li>watchdog(락 자동 갱신)이 없다</li>
     * </ul>
     *
     * <p>Redisson {@link org.redisson.api.RLock}이 이 모두를 처리한다.
     * {@code tryLock(waitTime, leaseTime, unit)}으로 대기 시간과 만료 시간을 명시한다.
     *
     * <p><b>파라미터 실험 포인트</b>
     * <ul>
     *   <li>{@code waitTime=0}: 락 없으면 즉시 실패 → 빠른 응답 (버튼 중복 클릭 방지)</li>
     *   <li>{@code waitTime=3}: 3초 대기 후 재시도 → 처리량 우선 (순차 처리 원할 때)</li>
     *   <li>{@code leaseTime=-1} (기본값): watchdog 활성화 → 비즈니스 로직이 길어져도 락 만료 없음</li>
     * </ul>
     *
     * <p>TODO Day 18 Step 4: build.gradle의 Redisson 의존성 주석을 해제하고,
     * 이 클래스 상단의 import 주석도 해제한 뒤 아래 메서드를 완성하세요.
     *
     *
     */
    /**
     * 좋아요 토글 — Redisson RLock 버전 (Day 18 Step 4).
     * <p>
     * waitTime  = 5초: 락을 얻지 못하면 5초 동안 재시도한다.
     * leaseTime = -1 : watchdog이 자동으로 락을 갱신한다.
     */
    @Transactional
    public LikeStatusResponse toggleLikeWithRedisson(Long loginMemberId, Long postId) {

        // ── 1. RLock 객체 생성 ────────────────────────────────────────────────
        // getLock()은 실제로 Redis에 접근하지 않는다.
        // 키 이름과 연결된 락 객체를 반환할 뿐이다.
        // 실제 Redis 명령은 tryLock() 시점에 발행된다.
        RLock lock = redissonClient.getLock("lock:like:" + postId);

        // ── 2. 락 획득 여부를 추적하는 플래그 ────────────────────────────────
        // finally에서 "내가 실제로 락을 획득했는가"를 확인하기 위해 필요하다.
        // tryLock이 예외를 던진 경우 acquired=false → unlock 호출하지 않는다.
        boolean acquired = false;

        try {
            // ── 3. 락 획득 시도 ───────────────────────────────────────────────
            // tryLock(waitTime=5, leaseTime=-1, unit=SECONDS)
            //   waitTime  = 5초: 락을 얻지 못하면 5초 동안 재시도
            //   leaseTime = -1 : watchdog 활성화, 비즈니스 로직이 길어도 락 유지
            acquired = lock.tryLock(30, -1, TimeUnit.SECONDS);

            if (!acquired) {
                // 5초를 기다렸는데도 락을 못 얻음 → 요청이 너무 많은 상황
                throw new LockAcquisitionException("요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.");
            }

            // ── 4. 비즈니스 로직 ──────────────────────────────────────────────
            // Redisson 락이 직렬화 지점이므로 findById만으로 충분하다.
            Post post = postRepository.findById(postId)
                    .orElseThrow(() -> new PostException(PostErrorCode.POST_NOT_FOUND));

            Member member = memberService.getReferenceById(loginMemberId);
            boolean alreadyLiked = postLikeRepository.existsByMemberAndPost(member, post);

            if (alreadyLiked) {
                postLikeRepository.deleteByMemberAndPost(member, post);
                post.changeLikeCountBy(-1);
                return new LikeStatusResponse(false, post.getLikeCount());
            }

            postLikeRepository.save(PostLike.create(member, post));
            post.changeLikeCountBy(1);
            return new LikeStatusResponse(true, post.getLikeCount());

        } catch (InterruptedException e) {
            // tryLock 대기 중 스레드가 인터럽트되면 InterruptedException이 발생한다.
            // interrupt() 상태를 복원해야 상위 코드가 인터럽트를 인식할 수 있다.
            Thread.currentThread().interrupt();
            throw new LockAcquisitionException("락 대기 중 인터럽트가 발생했습니다.", e);

        } finally {
            // acquired=true이고 현재 스레드가 락 보유자인 경우에만 해제한다.
            // isHeldByCurrentThread(): 다른 스레드의 락을 실수로 해제하는 사고를 막는다.
            if (acquired && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }
}
