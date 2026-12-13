package com.dothis.fintris.contextquestion.repository;

import com.dothis.fintris.contextquestion.entity.ContextRule;
import com.dothis.fintris.contextquestion.entity.QuestionType;
import com.dothis.fintris.user.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ContextRuleRepository extends JpaRepository<ContextRule, Long> {

    // 같은 사용자의 규칙 저장을 한 번에 하나씩 처리하려고 사용자 행을 잠근다.
    // match가 JSON이라 고유 키로 중복을 막을 수 없어서, 다른 질문에서 같은 규칙을 동시에 저장하는 경우를 이걸로 막는다
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :userId")
    Optional<User> lockUser(@Param("userId") Long userId);

    // match는 JSON이라 같은 유형 규칙을 가져와 자바에서 비교한다
    List<ContextRule> findAllByUser_IdAndQuestionType(Long userId, QuestionType questionType);

    @EntityGraph(attributePaths = {"category"})
    List<ContextRule> findAllByUser_IdOrderByCreatedAtDesc(Long userId);
}
