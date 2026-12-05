package com.bidvault.aifraud.dlq.mapper;

import com.bidvault.aifraud.dlq.model.dto.DlqMessageResponse;
import com.bidvault.aifraud.dlq.model.entity.DlqMessageEntity;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface DlqMapper {

    DlqMessageResponse toResponse(DlqMessageEntity entity);
}
