package com.occupify.core.listener;

import com.occupify.core.constant.MessageConstants;
import com.occupify.core.dto.request.BidListRpcRequest;
import com.occupify.core.dto.response.BidResponse;
import com.occupify.core.enums.UserRole;
import com.occupify.core.security.UserContext;
import com.occupify.core.service.BidService;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class BidRpcListener {

  private static final Set<String> ALLOWED_SORT_PROPERTIES =
      Set.of("createdAt", "updatedAt", "proposedRate");

  private final BidService bidService;
  private final RpcResponseFactory responseFactory;

  @RabbitListener(
      queues = "${app.rabbitmq.bid-list-queue:occupify.core.rpc.bid.list}",
      errorHandler = "agentRpcErrorHandler")
  public Object handleListBids(
      BidListRpcRequest request,
      @Header(name = "x-trace-id", required = false) String traceId,
      @Header(name = "x-run-id", required = false) String runId,
      @Header(name = "x-tool-call-id", required = false) String toolCallId) {
    if (traceId != null && !traceId.isBlank()) {
      MDC.put("traceId", traceId);
    }
    if (runId != null && !runId.isBlank()) {
      MDC.put("runId", runId);
    }
    if (toolCallId != null && !toolCallId.isBlank()) {
      MDC.put("toolCallId", toolCallId);
    }

    try {
      if (request == null || (request.projectId() == null && request.jobId() == null)) {
        throw new IllegalArgumentException("projectId or jobId is required");
      }
      if (request.employerId() == null) {
        throw new IllegalArgumentException("employerId is required");
      }

      Sort sort = parseAndValidateSort(request.sort());
      int page = (request.page() != null && request.page() >= 0) ? request.page() : 0;
      int size = (request.size() != null && request.size() > 0) ? Math.min(request.size(), 50) : 20;

      log.info(
          "[Agent RPC][traceId={}][toolCallId={}] Received list bids request: projectId={}, jobId={}, employerId={}, status={}",
          traceId,
          toolCallId,
          request.projectId(),
          request.jobId(),
          request.employerId(),
          request.status());

      Pageable pageable = PageRequest.of(page, size, sort);
      UserContext callerContext = new UserContext(request.employerId(), UserRole.USER, "");
      Page<BidResponse> result = bidService.getBids(request.toFilter(), pageable, callerContext);

      log.info(
          "[Agent RPC][traceId={}][toolCallId={}] List bids returned {} bids (page {}/{})",
          traceId,
          toolCallId,
          result.getNumberOfElements(),
          result.getNumber(),
          result.getTotalPages());

      return responseFactory.page(
          MessageConstants.BID_LIST_RETRIEVED,
          result.getContent(),
          result.getNumber(),
          result.getSize(),
          result.getTotalElements(),
          result.getTotalPages());
    } finally {
      MDC.remove("traceId");
      MDC.remove("runId");
      MDC.remove("toolCallId");
    }
  }

  private Sort parseAndValidateSort(String sortStr) {
    if (sortStr == null || sortStr.isBlank()) {
      return Sort.by(Sort.Direction.DESC, "createdAt");
    }
    String[] parts = sortStr.split(",");
    String property = parts[0].trim();
    if (!ALLOWED_SORT_PROPERTIES.contains(property)) {
      throw new IllegalArgumentException("Invalid sort property: " + property);
    }
    Sort.Direction direction =
        (parts.length > 1 && "asc".equalsIgnoreCase(parts[1].trim()))
            ? Sort.Direction.ASC
            : Sort.Direction.DESC;
    return Sort.by(direction, property);
  }
}
