package com.occupify.core.dto.request;

import com.occupify.core.enums.BidStatus;
import java.util.UUID;

public record BidListRpcRequest(
    UUID projectId,
    UUID jobId,
    UUID employerId,
    BidStatus status,
    Integer page,
    Integer size,
    String sort) {

  public BidFilterRequest toFilter() {
    return new BidFilterRequest(jobId, projectId, status, Boolean.FALSE);
  }
}
