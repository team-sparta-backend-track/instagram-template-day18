package com.example.instagramclone.domain.post.application;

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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;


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

    // TODO Day 18 Step 4: Redisson 활성화 후 아래 필드 주석을 해제하세요.
    // private final RedissonClient redissonClient;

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
        Post post = postRepository.findById(postId)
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
     * [Day 18 Step 3] Redis 분산 락을 직접 구현한 좋아요 토글.
     *
     * <p>락 키: {@code "lock:like:{postId}"}<br>
     * 락 값: UUID — 여러 서버가 떠 있어도 본인이 건 락인지 구별할 수 있다.<br>
     * 타임아웃: 3초 — 3초 안에 처리 못하면 락이 자동 해제된다.
     *
     * <p>단점: {@link RedisLockService#tryLock}은 대기 없이 즉시 실패한다.
     * 락을 못 얻으면 클라이언트에 바로 예외를 던지므로 처리량보다 응답 속도를 우선한다.
     * 대기 후 재시도가 필요하다면 Step 4의 Redisson {@code waitTime}을 활용한다.
     */
    @Transactional
    public LikeStatusResponse toggleLikeWithRedisLock(Long loginMemberId, Long postId) {
        // TODO Day 18 Step 3: 아래 골격을 채워 넣으세요.
        //
        //  1. 락 키·값 준비
        //
        //  2. 락 획득 시도 — 실패 시 예외
        //
        //  3. try-finally 로 비즈니스 로직 감싸기

        throw new UnsupportedOperationException("Day 18 Step 3에서 구현합니다.");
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
    @Transactional
    public LikeStatusResponse toggleLikeWithRedisson(Long loginMemberId, Long postId) {
        // TODO Day 18 Step 4
        throw new UnsupportedOperationException("Day 18 Step 4에서 구현합니다. (Redisson 의존성 먼저 활성화)");
    }
}
