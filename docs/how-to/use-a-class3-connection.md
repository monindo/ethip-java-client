# Use a class 3 connection

How-to guide. Send explicit messages over a CIP connection.

## When to use one

- The device asks for connected messaging.
- Your messages are larger than about 500 bytes, and the device accepts large connections.

In other cases, unconnected messages are simpler.

## Open

```java
CipConnection connection = client.openConnection(target, ConnectionOptions.defaults())
        .toCompletableFuture().join();
```

The client needs `originator(vendorId, serialNumber)`. The default size is 500 bytes. For a larger size, use
`withSize`. A size above 511 uses `Large_Forward_Open`. A device that refuses it gets 504 bytes.

## Send messages

A connection is a `MessageChannel`, so it works like the unconnected path.

```java
ServiceReply reply = connection.send(new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
        CipPath.of(new ClassId(1), new InstanceId(1), new AttributeId(1)), CipData.empty()))
        .toCompletableFuture().join();
```

Tags work over it too:

```java
LogixClient logix = client.logix(connection);
TagValue value = logix.readTag("Counter").toCompletableFuture().join();
```

A request larger than `maxRequestOctets()` fails before it is sent.

## Close

```java
connection.close();
```

`close` sends `Forward_Close`, so that the device frees the connection.

## When it stops working

A connection ends with its TCP connection. A request that gets no reply in time also ends the TCP connection. The next
`send` fails with `ConnectionClosedException`. Open a new connection.
