package com.example.customers;

/**
 * A customer as a client sends it. Every field is a string, and any of them may be null or
 * malformed.
 */
public record CustomerDto(String id, String email, String age, String tier) {}
