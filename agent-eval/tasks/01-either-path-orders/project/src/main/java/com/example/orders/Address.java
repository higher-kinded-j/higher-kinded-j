package com.example.orders;

/** A postal address; any part may be null when the customer has not given it. */
public record Address(String street, String country) {}
