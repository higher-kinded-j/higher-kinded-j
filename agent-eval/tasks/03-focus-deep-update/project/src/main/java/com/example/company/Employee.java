package com.example.company;

import java.math.BigDecimal;

public record Employee(String id, String name, Address address, BigDecimal salary) {}
