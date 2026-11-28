package com.example.api.application.port.out;
import com.example.api.domain.entity.*;
public interface AccountData {
  UserProfile update(AuthenticatedUser user, ProfileDraft draft);
  UserProfile synchronizeEmail(String uid, String email);
  void requestDeletion(String uid);
  void checkEmail(String uid, String email);
}
