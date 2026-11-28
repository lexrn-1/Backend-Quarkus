package com.example.api.application.port.in;
import com.example.api.domain.entity.*;
public interface ManageAccount {
  UserProfile update(AuthenticatedUser user, ProfileDraft draft);
  UserProfile synchronizeEmail(AuthenticatedUser user);
  void checkEmail(AuthenticatedUser user, String email);
  void delete(AuthenticatedUser user);
}
