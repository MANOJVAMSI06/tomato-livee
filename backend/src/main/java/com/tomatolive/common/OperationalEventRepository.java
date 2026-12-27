package com.tomatolive.common;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OperationalEventRepository extends JpaRepository<OperationalEvent, String> {
    List<OperationalEvent> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
