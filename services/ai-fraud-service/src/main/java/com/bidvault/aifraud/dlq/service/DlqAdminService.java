package com.bidvault.aifraud.dlq.service;

import com.bidvault.aifraud.dlq.mapper.DlqMapper;
import com.bidvault.aifraud.dlq.model.dto.DlqMessageResponse;
import com.bidvault.aifraud.dlq.model.entity.DlqMessageEntity;
import com.bidvault.aifraud.dlq.model.entity.DlqMessageStatus;
import com.bidvault.aifraud.dlq.repository.DlqMessageRepository;
import com.bidvault.aifraud.exception.AiFraudErrorCode;
import com.bidvault.common.web.exception.BidVaultException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DlqAdminService {

    private final DlqMessageRepository dlqRepository;
    private final DlqMapper dlqMapper;
    private final KafkaTemplate<String, String> kafkaTemplate;

    @Transactional(readOnly = true)
    public Page<DlqMessageResponse> list(DlqMessageStatus status, Pageable pageable) {
        Page<DlqMessageEntity> page = status == null
                ? dlqRepository.findAllByOrderByCreatedAtDesc(pageable)
                : dlqRepository.findByStatusOrderByCreatedAtDesc(status, pageable);
        return page.map(dlqMapper::toResponse);
    }

    @Transactional
    public DlqMessageResponse replay(UUID id) {
        DlqMessageEntity entity = requirePending(id);
        kafkaTemplate.send(entity.getOriginalTopic(), entity.getMessageKey(), entity.getPayload());
        entity.setStatus(DlqMessageStatus.REPLAYED);
        entity.setResolvedAt(Instant.now());
        return dlqMapper.toResponse(dlqRepository.save(entity));
    }

    @Transactional
    public DlqMessageResponse resolveStatus(UUID id, DlqMessageStatus status) {
        DlqMessageEntity entity = requirePending(id);
        entity.setStatus(status);
        entity.setResolvedAt(Instant.now());
        return dlqMapper.toResponse(dlqRepository.save(entity));
    }

    private DlqMessageEntity requirePending(UUID id) {
        DlqMessageEntity entity = dlqRepository.findById(id)
                .orElseThrow(() -> new BidVaultException(AiFraudErrorCode.DLQ_NOT_FOUND));
        if (entity.getStatus() != DlqMessageStatus.PENDING) {
            throw new BidVaultException(AiFraudErrorCode.DLQ_ALREADY_RESOLVED);
        }
        return entity;
    }
}
