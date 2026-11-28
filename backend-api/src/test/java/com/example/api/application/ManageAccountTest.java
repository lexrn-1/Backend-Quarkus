package com.example.api.application;
import com.example.api.application.port.out.*;
import com.example.api.application.usecase.ManageAccountUseCase;
import com.example.api.domain.entity.*;
import com.example.api.domain.exception.IdentityException;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;
class ManageAccountTest {
  private static class Data implements AccountData {
    String deleted, checked, synchronizedEmail;
    public UserProfile update(AuthenticatedUser u, ProfileDraft d) {
      return new UserProfile(u.uid(),u.email(),d.firstName(),d.lastName(),d.username(),d.usernameNormalized(),d.avatar(),UserProfile.Status.COMPLETE,null,null);
    }
    public UserProfile synchronizeEmail(String uid, String email) { synchronizedEmail = email; return null; }
    public void requestDeletion(String uid) { deleted = uid; }
    public void checkEmail(String uid, String email) { checked = email; }
  }
  private final AuthenticatedUser user = new AuthenticatedUser("trusted", "old@example.test", null,null,"password","hash",Instant.now().plusSeconds(60));
  @Test void editsAndDeletionUseTrustedUidAndEmailSyncUsesAuthCanonicalEmail() {
    var data = new Data();
    var identity = new AccountIdentity() {
      public String currentEmail(String uid) { assertEquals("trusted", uid); return "new@example.test"; }
      public void checkEmail(String uid, String email) {}
    };
    var app = new ManageAccountUseCase(data, identity, new EmailPolicy(Set.of()));
    var result = app.update(user, new ProfileDraft(" Ana ","Pérez","New_Name","avatar-2"));
    assertEquals("Ana", result.firstName()); assertEquals("trusted", result.uid());
    app.synchronizeEmail(user); assertEquals("new@example.test", data.synchronizedEmail);
    app.delete(user); assertEquals("trusted", data.deleted);
    app.checkEmail(user, "NEW@example.test"); assertEquals("new@example.test", data.checked);
  }
  @Test void emailDomainFailurePreventsAnyAvailabilityLookup() {
    var data = new Data();
    var identity = new AccountIdentity() {
      public String currentEmail(String uid) { return "outside@example.test"; }
      public void checkEmail(String uid, String email) { fail("Must validate before lookup"); }
    };
    var app = new ManageAccountUseCase(data, identity, new EmailPolicy(Set.of("university.edu")));
    assertThrows(IdentityException.class, () -> app.checkEmail(user,"outside@example.test"));
    assertThrows(IdentityException.class, () -> app.synchronizeEmail(user));
    assertNull(data.checked); assertNull(data.synchronizedEmail);
  }
}
