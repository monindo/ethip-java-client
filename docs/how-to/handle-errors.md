# Handle errors

How-to guide. Tell failures apart and react to them.

## Find the cause

A failed stage completes with an `EthipException`. With `join()`, it is the cause of a `CompletionException`.

```java
try {
    client.logix(target).readTag("Counter").toCompletableFuture().join();
} catch (CompletionException e) {
    switch (e.getCause()) {
        case CipException refused -> System.out.println("device refused: " + refused.status());
        case EthipTimeoutException late -> System.out.println("no answer in time");
        case ConnectionClosedException gone -> System.out.println("connection lost");
        case OverloadException busy -> System.out.println("too many requests waiting");
        default -> throw e;
    }
}
```

| Exception | Meaning | What to do |
|---|---|---|
| `CipException` | the device answered with a CIP error | read the [status codes](../reference/status-codes.md) |
| `PcccException` | the controller refused a PCCC command | read the [PCCC status](../reference/status-codes.md#pccc-status) |
| `EncapsulationException` | the device refused the message itself | check the address; open a new session |
| `EthipTimeoutException` | no answer arrived in time | check the network; raise `requestTimeout` |
| `ConnectionClosedException` | the connection is closed | send again, for a read only |
| `OverloadException` | a bound of the library is reached | slow down; raise the bound |
| `MalformedMessageException` | a reply does not decode | read the diagnostics; the device may not follow the protocol |

## After a reply that does not decode

The request fails with `MalformedMessageException`. What happens next depends on the faulty part of the reply.

| Faulty part | Connection to the device |
|---|---|
| The list of items that carries the message, for example a wrong length or extra octets | the client closes it |
| The CIP reply or its data, for example a missing reply bit or a bad tag value | stays open |

When the client closes the connection:

- A request that waits for its turn goes on a new connection.
- A request that already waits for its reply fails with `ConnectionClosedException`.
- A `CipConnection` on that connection ends. Open a new one.

The next request opens a new connection. You do not have to do anything else.

## Retry

The client can retry reads:

```java
EthipClient retrying = EthipClient.builder()
        .originator(vendorId, serialNumber)
        .retries(2)
        .anomalyReports(true)
        .build();
```

It retries only services that read, after a timeout or a lost connection. It never retries a PCCC request. **It never retries a write.** After a write
that times out, read the value, and then decide.

## Watch what happens

A `DiagnosticListener` receives events. Events whose type starts with `SECURITY_` report refused, unexpected or
malformed traffic.

```java
EthipClient watched = EthipClient.builder()
        .anomalyReports(true)
        .originator(vendorId, serialNumber)
        .diagnostics(event -> System.out.println(event.type() + " " + event.peer() + " " + event.detail()))
        .build();
```

`statistics()` gives a count of each event type:

```java
long timeouts = client.statistics().count(DiagnosticEvent.Type.TIMEOUT);
```
