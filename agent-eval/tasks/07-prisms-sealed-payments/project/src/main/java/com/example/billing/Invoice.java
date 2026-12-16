package com.example.billing;

import java.util.List;

public record Invoice(String number, List<Payment> payments) {}
