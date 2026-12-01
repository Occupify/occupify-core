package com.occupify.core.listener;

import com.occupify.core.entity.project.Project;
import com.occupify.core.enums.ProjectStatus;
import com.occupify.core.event.ProjectCloseRequestedEvent;
import com.occupify.core.event.ProjectClosedEvent;
import com.occupify.core.event.domain.ProjectClosedDomainEvent;
import com.occupify.core.producer.ProjectEventProducer;
import com.occupify.core.repository.project.ProjectRepository;
import com.occupify.core.service.JobLifecycleService;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
@RequiredArgsConstructor
public class ProjectEventListener {

  private final ProjectRepository projectRepository;
  private final JobLifecycleService jobLifecycleService;
  private final ApplicationEventPublisher applicationEventPublisher;
  private final ProjectEventProducer projectEventProducer;

  @RabbitListener(queues = "${app.rabbitmq.project-core-queue:occupify.core.project.queue}")
  @Transactional
  public void handleProjectCloseRequested(ProjectCloseRequestedEvent event) {
    if (event == null || event.projectId() == null) {
      log.warn("[Core Project Listener] Received invalid ProjectCloseRequestedEvent: {}", event);
      return;
    }

    log.info(
        "[Core Project Listener] Processing ProjectCloseRequestedEvent for project [{}] (admin=[{}])",
        event.projectId(),
        event.requestedByAdminId());

    Project project = projectRepository.findWithEmployerById(event.projectId()).orElse(null);
    if (project == null) {
      log.warn(
          "[Core Project Listener] Project [{}] not found in core database; skipping close request",
          event.projectId());
      return;
    }

    if (project.getStatus() == ProjectStatus.CLOSED) {
      log.info(
          "[Core Project Listener] Project [{}] is already CLOSED; idempotent no-op",
          event.projectId());
      return;
    }

    LocalDateTime closedAt = LocalDateTime.now();
    project.setStatus(ProjectStatus.CLOSED);
    project.setClosedAt(closedAt);
    Project closed = projectRepository.saveAndFlush(project);

    jobLifecycleService.closeProjectJobs(closed.getId());

    applicationEventPublisher.publishEvent(
        new ProjectClosedDomainEvent(
            UUID.randomUUID(),
            closed.getId(),
            closed.getVersion() != null ? closed.getVersion() : 0L,
            closed.getClosedAt() != null ? closed.getClosedAt() : closedAt));

    Instant closedInstant =
        closed.getClosedAt() != null
            ? closed.getClosedAt().atZone(ZoneId.systemDefault()).toInstant()
            : Instant.now();

    projectEventProducer.publishProjectClosed(
        new ProjectClosedEvent(
            closed.getId(),
            closed.getTitle(),
            closed.getEmployer() != null ? closed.getEmployer().getId() : null,
            closed.getEmployer() != null ? closed.getEmployer().getEmail() : null,
            event.requestedByAdminId(),
            "ADMIN",
            closedInstant));

    log.info(
        "[Core Project Listener] Closed project [{}] and published ProjectClosedEvent",
        closed.getId());
  }
}
