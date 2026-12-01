package com.occupify.core.listener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.occupify.core.entity.project.Project;
import com.occupify.core.entity.user.User;
import com.occupify.core.enums.ProjectStatus;
import com.occupify.core.event.ProjectCloseRequestedEvent;
import com.occupify.core.event.ProjectClosedEvent;
import com.occupify.core.event.domain.ProjectClosedDomainEvent;
import com.occupify.core.producer.ProjectEventProducer;
import com.occupify.core.repository.project.ProjectRepository;
import com.occupify.core.service.JobLifecycleService;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class ProjectEventListenerTest {

  @Mock private ProjectRepository projectRepository;
  @Mock private JobLifecycleService jobLifecycleService;
  @Mock private ApplicationEventPublisher applicationEventPublisher;
  @Mock private ProjectEventProducer projectEventProducer;

  private ProjectEventListener listener;

  @BeforeEach
  void setUp() {
    listener =
        new ProjectEventListener(
            projectRepository,
            jobLifecycleService,
            applicationEventPublisher,
            projectEventProducer);
  }

  @Test
  @DisplayName("Should close OPEN project, close jobs, and publish ProjectClosedEvent")
  void handleProjectCloseRequested_shouldCloseOpenProject() {
    UUID projectId = UUID.randomUUID();
    UUID employerId = UUID.randomUUID();
    UUID adminId = UUID.randomUUID();

    User employer = new User();
    employer.setId(employerId);
    employer.setEmail("employer@occupify.com");

    Project project = new Project();
    project.setId(projectId);
    project.setTitle("Test Project");
    project.setEmployer(employer);
    project.setStatus(ProjectStatus.OPEN);

    when(projectRepository.findWithEmployerById(projectId)).thenReturn(Optional.of(project));
    when(projectRepository.saveAndFlush(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));

    listener.handleProjectCloseRequested(
        new ProjectCloseRequestedEvent(projectId, adminId, "Policy violation", Instant.now()));

    assertThat(project.getStatus()).isEqualTo(ProjectStatus.CLOSED);
    assertThat(project.getClosedAt()).isNotNull();
    verify(jobLifecycleService).closeProjectJobs(projectId);
    verify(applicationEventPublisher).publishEvent(any(ProjectClosedDomainEvent.class));

    ArgumentCaptor<ProjectClosedEvent> captor = ArgumentCaptor.forClass(ProjectClosedEvent.class);
    verify(projectEventProducer).publishProjectClosed(captor.capture());
    assertThat(captor.getValue().projectId()).isEqualTo(projectId);
    assertThat(captor.getValue().actorId()).isEqualTo(adminId);
    assertThat(captor.getValue().actorRole()).isEqualTo("ADMIN");
  }

  @Test
  @DisplayName("Should be idempotent when project is already CLOSED")
  void handleProjectCloseRequested_shouldBeIdempotent() {
    UUID projectId = UUID.randomUUID();
    Project project = new Project();
    project.setId(projectId);
    project.setStatus(ProjectStatus.CLOSED);

    when(projectRepository.findWithEmployerById(projectId)).thenReturn(Optional.of(project));

    listener.handleProjectCloseRequested(
        new ProjectCloseRequestedEvent(projectId, UUID.randomUUID(), null, Instant.now()));

    verify(projectRepository, never()).saveAndFlush(any());
    verify(jobLifecycleService, never()).closeProjectJobs(any());
    verify(projectEventProducer, never()).publishProjectClosed(any());
  }

  @Test
  @DisplayName("Should ignore null or missing project")
  void handleProjectCloseRequested_shouldIgnoreInvalidOrMissing() {
    UUID missingId = UUID.randomUUID();
    when(projectRepository.findWithEmployerById(missingId)).thenReturn(Optional.empty());

    listener.handleProjectCloseRequested(null);
    listener.handleProjectCloseRequested(
        new ProjectCloseRequestedEvent(null, UUID.randomUUID(), null, Instant.now()));
    listener.handleProjectCloseRequested(
        new ProjectCloseRequestedEvent(missingId, UUID.randomUUID(), null, Instant.now()));

    verify(projectRepository, never()).saveAndFlush(any());
    verify(projectEventProducer, never()).publishProjectClosed(any());
  }
}
