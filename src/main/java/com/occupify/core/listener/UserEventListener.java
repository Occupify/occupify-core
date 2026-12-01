package com.occupify.core.listener;

import com.occupify.core.entity.user.User;
import com.occupify.core.enums.UserRole;
import com.occupify.core.enums.UserStatus;
import com.occupify.core.event.UserActivatedEvent;
import com.occupify.core.event.UserStatusChangedEvent;
import com.occupify.core.repository.user.UserRepository;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Slf4j
@Component
@RequiredArgsConstructor
public class UserEventListener {

  private final UserRepository userRepository;

  @RabbitListener(queues = "${app.rabbitmq.user-queue:occupify.core.user.queue}")
  @Transactional
  public void handleUserActivated(UserActivatedEvent event) {
    if (event == null || event.userId() == null || !StringUtils.hasText(event.email())) {
      log.warn("[Event Listener] Received invalid UserActivatedEvent: {}", event);
      return;
    }

    String email = event.email().trim().toLowerCase();
    log.info(
        "[Event Listener] Processing user activated event for user [{}] ({})",
        event.userId(),
        email);

    User user =
        userRepository
            .findById(event.userId())
            .orElseGet(() -> userRepository.findByEmail(email).orElseGet(User::new));

    user.setId(event.userId());
    user.setEmail(email);
    if (StringUtils.hasText(event.fullName())) {
      user.setFullName(event.fullName().trim());
    }
    user.setRole(parseRole(event.role()));
    user.setStatus(parseStatus(event.status()));

    userRepository.save(user);
    log.info(
        "[Event Listener] Successfully synced activated user [{}] ({}) to core database",
        event.userId(),
        email);
  }

  @RabbitListener(queues = "${app.rabbitmq.user-status-queue:occupify.core.user-status.queue}")
  @Transactional
  public void handleUserStatusChanged(UserStatusChangedEvent event) {
    if (event == null || event.userId() == null || !StringUtils.hasText(event.status())) {
      log.warn("[Event Listener] Received invalid UserStatusChangedEvent: {}", event);
      return;
    }

    UserStatus targetStatus;
    try {
      targetStatus = UserStatus.valueOf(event.status().trim().toUpperCase());
    } catch (IllegalArgumentException e) {
      log.warn(
          "[Event Listener] Unknown user status [{}] in UserStatusChangedEvent for user [{}], ignoring",
          event.status(),
          event.userId());
      return;
    }

    User user = userRepository.findById(event.userId()).orElse(null);
    if (user == null) {
      log.warn(
          "[Event Listener] User [{}] not found in core database; skipping status update to [{}]",
          event.userId(),
          targetStatus);
      return;
    }

    boolean needsDeletedAt = targetStatus == UserStatus.DELETED && user.getDeletedAt() == null;
    if (user.getStatus() == targetStatus && !needsDeletedAt) {
      log.info(
          "[Event Listener] User [{}] already has status [{}]; idempotent no-op",
          user.getId(),
          targetStatus);
      return;
    }

    user.setStatus(targetStatus);
    if (needsDeletedAt) {
      Instant occurredAt = event.occurredAt() != null ? event.occurredAt() : Instant.now();
      user.setDeletedAt(LocalDateTime.ofInstant(occurredAt, ZoneId.systemDefault()));
    }
    userRepository.save(user);
    log.info(
        "[Event Listener] Synced user [{}] status to [{}] in core database (admin=[{}])",
        user.getId(),
        targetStatus,
        event.changedByAdminId());
  }

  private UserRole parseRole(String roleStr) {
    if (StringUtils.hasText(roleStr) && UserRole.isAdmin(roleStr)) {
      return UserRole.ADMIN;
    }
    return UserRole.USER;
  }

  private UserStatus parseStatus(String statusStr) {
    if (!StringUtils.hasText(statusStr)) {
      return UserStatus.ACTIVE;
    }
    try {
      return UserStatus.valueOf(statusStr.trim().toUpperCase());
    } catch (IllegalArgumentException e) {
      log.warn("[Event Listener] Unknown user status [{}], defaulting to ACTIVE", statusStr);
      return UserStatus.ACTIVE;
    }
  }
}
