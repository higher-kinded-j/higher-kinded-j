package com.example.billing;

import java.math.BigDecimal;

/** One way an invoice was paid. */
public sealed interface Payment {

  record Card(String lastFour, BigDecimal amount) implements Payment {}

  record BankTransfer(String reference, BigDecimal amount) implements Payment {}

  record Voucher(String code, BigDecimal amount) implements Payment {}
}
