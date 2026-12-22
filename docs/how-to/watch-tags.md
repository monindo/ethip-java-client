# Watch tags

How-to guide. Get the values of tags when they change. EtherNet/IP has no notification for a tag, so the client
reads the tags again and again.

## Subscribe

```java
LogixClient logix = client.logix(target);
List<TagName> tags = List.of(new TagName("Counter"), new TagName("Setpoint"));
TagListener listener = new TagListener() {
    @Override
    public void changed(List<TagResult> changes) {
        for (TagResult change : changes) {
            System.out.println(change.name() + " " + change.status() + " " + change.value());
        }
    }

    @Override
    public void failed(Throwable cause) {
        System.out.println("The values are stale: " + cause.getMessage());
    }

    @Override
    public void recovered() {
        System.out.println("The values are current again.");
    }
};
TagSubscription subscription = logix.subscribe(tags, Duration.ofSeconds(1), 0.5, listener);
```

The first call of `changed` has all tags. Each later call has only the tags that changed. Here, a number is a change
when it moves by more than `0.5` from the last value that you got. Leave the deadband out to get every change.

Do not wait for another request inside the listener.

## Watch structures

A subscription gives a structure as bytes. Decode it with the tag name:

```java
TagSubscription subscription = logix.subscribe(List.of(new TagName("Pump")), Duration.ofSeconds(1),
        changes -> {
            for (TagResult change : changes) {
                if (change.value().isPresent()
                        && change.value().get().elements().get(0) instanceof CipValue.Structure value) {
                    logix.decodeStructures(change.name(), value)
                            .thenAccept(pumps -> System.out.println(pumps.get(0).toMap()));
                }
            }
        });
```

## Stop

```java
subscription.close();
```

Closing the client also stops its subscriptions.

## After a lost connection

A subscription from `client.logix(target)` continues by itself. It calls `failed` once, waits longer after each
failed read, then calls `recovered` and reports all tags. A subscription over a
[class 3 connection](use-a-class3-connection.md) cannot continue: make a new one on a new connection.
