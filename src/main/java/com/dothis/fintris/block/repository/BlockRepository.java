package com.dothis.fintris.block.repository;

import com.dothis.fintris.block.entity.Block;
import com.dothis.fintris.block.entity.BlockType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

// 삭제된 블록(deleted_at not null)은 조회에서 제외한다
public interface BlockRepository extends JpaRepository<Block, Long> {

    List<Block> findAllByUser_IdAndDeletedAtIsNullOrderByDisplayOrderAsc(Long userId);

    // 월간 리포트: 지난 달 실적에는 그 뒤에 삭제한 블록도 들어가야 해서 삭제된 블록까지 가져온다
    List<Block> findAllByUser_IdOrderByDisplayOrderAsc(Long userId);

    List<Block> findAllByUser_IdAndTypeAndDeletedAtIsNullOrderByDisplayOrderAsc(Long userId, BlockType type);

    // 주인 확인(403)은 서비스에서 하므로 user 조건 없이 찾는다
    Optional<Block> findByIdAndDeletedAtIsNull(Long blockId);

    // 새 블록을 맨 뒤에 두기 위해 현재 가장 큰 display_order를 찾는다
    Optional<Block> findTopByUser_IdAndDeletedAtIsNullOrderByDisplayOrderDesc(Long userId);

    // 기간이 끝났는데 다음 달로 안 넘어간 블록 (사용형 기간 넘기기)
    List<Block> findAllByTypeAndDeletedAtIsNullAndDueDateBefore(BlockType type, LocalDate date);

    boolean existsByUser_IdAndIsDefaultTrueAndDeletedAtIsNull(Long userId);

    Optional<Block> findFirstByUser_IdAndIsDefaultTrueAndDeletedAtIsNull(Long userId);

    // 미배분 잔액 = 실제 잔액 - 블록 잔액 합
    @Query("select coalesce(sum(b.balance), 0) from Block b where b.user.id = :userId and b.deletedAt is null")
    long sumBalanceByUserId(@Param("userId") Long userId);
}
