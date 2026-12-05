package com.bidvault.aifraud.dlq.repository;

import com.bidvault.aifraud.dlq.model.entity.DlqMessageEntity;
import com.bidvault.aifraud.dlq.model.entity.DlqMessageStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface DlqMessageRepository extends JpaRepository<DlqMessageEntity, UUID> {

    Page<DlqMessageEntity> findByStatusOrderByCreatedAtDesc(DlqMessageStatus status, Pageable pageable);

    Page<DlqMessageEntity> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
