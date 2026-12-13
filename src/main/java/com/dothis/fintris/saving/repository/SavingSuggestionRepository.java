package com.dothis.fintris.saving.repository;

import com.dothis.fintris.saving.entity.SavingSuggestion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SavingSuggestionRepository extends JpaRepository<SavingSuggestion, Long> {

    List<SavingSuggestion> findAllByUser_IdAndBaseMonth(Long userId, String baseMonth);
}
