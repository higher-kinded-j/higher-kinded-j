package com.example.customers;

import java.util.UUID;

/** The domain's customer. */
public record Customer(UUID id, String email, Integer age, Tier tier) {}
