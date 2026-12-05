package com.bidvault.aifraud.dlq;

import com.bidvault.aifraud.dlq.mapper.DlqMapper;
import com.bidvault.aifraud.dlq.model.entity.DlqMessageEntity;
import com.bidvault.aifraud.dlq.model.entity.DlqMessageStatus;
import com.bidvault.aifraud.dlq.repository.DlqMessageRepository;
import com.bidvault.aifraud.dlq.service.DlqAdminService;
import com.bidvault.aifraud.dlq.service.DlqCollectorConsumer;
import com.bidvault.aifraud.exception.AiFraudErrorCode;
import com.bidvault.common.web.exception.BidVaultException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DlqServiceTest {

    @Mock
    private DlqMessageRepository dlqRepository;
    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private DlqCollectorConsumer collectorConsumer;
    private DlqAdminService adminService;

    @BeforeEach
    void setUp() {
        collectorConsumer = new DlqCollectorConsumer(dlqRepository, new ObjectMapper());
        adminService = new DlqAdminService(dlqRepository, Mappers.getMapper(DlqMapper.class), kafkaTemplate);
    }

    @Test
    void collectorPersistsDltHeadersAndPayload() {
        ConsumerRecord<String, String> dltRecord = new ConsumerRecord<>(
                "wallet.commands.DLT", 1, 42L, "auc-1", "{\"auctionId\":\"auc-1\"}");
        dltRecord.headers().add(KafkaHeaders.DLT_ORIGINAL_TOPIC, "wallet.commands".getBytes(StandardCharsets.UTF_8));
        dltRecord.headers().add(KafkaHeaders.DLT_ORIGINAL_PARTITION, ByteBuffer.allocate(4).putInt(2).array());
        dltRecord.headers().add(KafkaHeaders.DLT_ORIGINAL_OFFSET, ByteBuffer.allocate(8).putLong(199L).array());
        dltRecord.headers().add(KafkaHeaders.DLT_EXCEPTION_MESSAGE, "Lock timeout".getBytes(StandardCharsets.UTF_8));

        collectorConsumer.onDeadLetter(dltRecord);

        ArgumentCaptor<DlqMessageEntity> captor = ArgumentCaptor.forClass(DlqMessageEntity.class);
        verify(dlqRepository).save(captor.capture());
        DlqMessageEntity saved = captor.getValue();
        assertThat(saved.getOriginalTopic()).isEqualTo("wallet.commands");
        assertThat(saved.getDltTopic()).isEqualTo("wallet.commands.DLT");
        assertThat(saved.getPartitionId()).isEqualTo(2);
        assertThat(saved.getOffsetId()).isEqualTo(199L);
        assertThat(saved.getExceptionMessage()).isEqualTo("Lock timeout");
        assertThat(saved.getStatus()).isEqualTo(DlqMessageStatus.PENDING);
    }

    @Test
    void replaySendsMessageToOriginalTopicAndRejectsAlreadyResolved() {
        UUID id = UUID.randomUUID();
        DlqMessageEntity entity = new DlqMessageEntity();
        entity.setId(id);
        entity.setOriginalTopic("wallet.commands");
        entity.setDltTopic("wallet.commands.DLT");
        entity.setMessageKey("auc-9");
        entity.setPayload("{\"auctionId\":\"auc-9\"}");
        entity.setStatus(DlqMessageStatus.PENDING);

        when(dlqRepository.findById(id)).thenReturn(Optional.of(entity));
        when(dlqRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        var replayed = adminService.replay(id);
        assertThat(replayed.status()).isEqualTo(DlqMessageStatus.REPLAYED);
        verify(kafkaTemplate).send("wallet.commands", "auc-9", "{\"auctionId\":\"auc-9\"}");

        assertThatThrownBy(() -> adminService.replay(id))
                .isInstanceOf(BidVaultException.class)
                .extracting(ex -> ((BidVaultException) ex).getErrorDescriptor())
                .isEqualTo(AiFraudErrorCode.DLQ_ALREADY_RESOLVED);
    }
}
