package com.example.api.application.usecase;
import com.example.api.application.port.in.ManageAccount;
import com.example.api.application.port.out.*;
import com.example.api.domain.entity.*;
import java.util.Locale;
public final class ManageAccountUseCase implements ManageAccount {
  private final AccountData data;
  private final AccountIdentity identity;
  private final EmailPolicy emails;
  public ManageAccountUseCase(AccountData data, AccountIdentity identity, EmailPolicy emails) {
    this.data = data; this.identity = identity; this.emails = emails;
  }
  public UserProfile update(AuthenticatedUser user, ProfileDraft draft) { return data.update(user, draft); }
  public UserProfile synchronizeEmail(AuthenticatedUser user) {
    String email = identity.currentEmail(user.uid());
    emails.validate(email);
    return data.synchronizeEmail(user.uid(), email);
  }
  public void checkEmail(AuthenticatedUser user, String email) {
    emails.validate(email);
    String normalized = email.strip().toLowerCase(Locale.ROOT);
    identity.checkEmail(user.uid(), normalized);
    data.checkEmail(user.uid(), normalized);
  }
  public void delete(AuthenticatedUser user) { data.requestDeletion(user.uid()); }
}
