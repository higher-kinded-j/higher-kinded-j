package com.example.signup;

/** A sign-up as a client posts it. Any field may be missing, and so null. */
public record SignupRequest(String username, String email, String age) {}
