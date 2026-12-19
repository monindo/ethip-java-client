# Use the asynchronous API

How-to guide. Read many values without blocking a thread.

## Compose stages

```java
LogixClient logix = client.logix(target);
CompletionStage<Long> total = logix.readTag("Counter")
        .thenCombine(logix.readTag("Setpoint"), (a, b) ->
                ((CipValue.Integral) a.elements().get(0)).value() + ((CipValue.Integral) b.elements().get(0)).value());
total.whenComplete((sum, failure) -> System.out.println(failure == null ? "sum " + sum : "failed " + failure));
```

Requests to one device queue up. By default, one is in flight at a time, and 64 can wait.

## Read many tags

Use `readTags` for many single values. It sends them in few packets.

```java
List<TagResult> results = logix.readTags(List.of(new TagName("Counter"), new TagName("Setpoint")))
        .toCompletableFuture().join();
```

## Bound the wait

Each request has the timeout of `ClientLimits.requestTimeout`, 3 seconds by default. To change it:

```java
ClientLimits d = ClientLimits.defaults();
ClientLimits patient = new ClientLimits(d.requestsInFlightPerConnection(), d.queuedRequestsPerConnection(),
        Duration.ofSeconds(10), d.reassemblyOctets(), d.tagsPerBrowse(), d.cachedTemplates(), d.discoveryEntries());
```

## Callbacks

Stages complete on one callback thread. A long task in a callback delays all others. Do not wait there for another
request: move long work to your own executor.

```java
ExecutorService workers = Executors.newFixedThreadPool(4);
EthipClient pooled = EthipClient.builder()
        .originator(vendorId, serialNumber)
        .callbackExecutor(workers)
        .anomalyReports(true)
        .build();
```

The client does not shut your executor down.
