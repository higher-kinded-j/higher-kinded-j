This is a Gradle project that uses the Higher-Kinded-J library, version @HKJ_VERSION@, through its Gradle plugin.

`OrderService.placeOrder` in `src/main/java/com/example/orders/OrderService.java` is a chain of null checks and a try/catch that throws `OrderException`. Rewrite it with Higher-Kinded-J's Effect Path API so that it no longer throws, and has this signature:

```java
public EitherPath<OrderError, Receipt> placeOrder(String customerId, String sku, int quantity)
```

Each failure becomes a variant of the sealed `OrderError` in `OrderError.java`:

- no customer with that id: `CustomerNotFound(customerId)`
- a customer with no address, or no country in it: `NoShippingCountry(customerId)`
- an unknown product, or stock that cannot be reserved: `OutOfStock(sku)`
- a `PaymentException` from the gateway: `PaymentDeclined(message)`, with the exception's message

The checks run in the order they run now, and the first failure ends the order: nothing after it is called. Compose the steps with the path's own operations, such as `via`, or with `ForPath`, rather than with early returns. A successful order returns the same `Receipt` as today.
