package com.example.api.application.port.out;
public interface AccountIdentity {
  String currentEmail(String uid);
  void checkEmail(String uid, String email);
}
