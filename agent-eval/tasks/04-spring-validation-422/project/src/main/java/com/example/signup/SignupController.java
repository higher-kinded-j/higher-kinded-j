package com.example.signup;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/signups")
public class SignupController {

  @PostMapping
  public Member signUp(@RequestBody SignupRequest request) {
    return new Member(request.username(), request.email(), Integer.parseInt(request.age()));
  }
}
