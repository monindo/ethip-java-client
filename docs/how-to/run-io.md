# Run an I/O connection

How-to guide. Exchange cyclic (class 1) data with a remote I/O device or a drive.
New to I/O connections? Do [First I/O connection](../tutorials/first-io-connection.md) first.

## Before you start

- Use an isolated network. I/O data has no authentication and no encryption.
- Allow UDP port 2222 from the device to this host. Only one program on the host can use that port.
- Read the connection points and data sizes of the device in its documentation or EDS file.
- Make sure that no other controller owns the device outputs.

## Steps

1. Build and connect the client with `originator(vendorId, serialNumber)`.
2. Open the connection. The arguments are the output point, its size, the input point and its size. `target` names
   the device, for example `EthipTarget.of("192.0.2.10")`.

```java
IoOptions options = IoOptions.exclusiveOwner(150, 32, 100, 32)
        .intervals(Duration.ofMillis(20), Duration.ofMillis(20))
        .build();
IoConnection io = client.openIo(target, options, new IoListener() {
    @Override
    public void inputChanged(CipData data, boolean run) {
        // the device sent new data
    }

    @Override
    public void ended(String reason) {
        // the connection is gone: put your process in its safe state
    }
}).toCompletableFuture().join();
```

3. Set the output data, then go to run. The connection starts in idle.

```java
io.output(CipData.of(bytes));
io.run(true);
```

4. Close the connection with `io.close()`.

## Other connection types

| You want | Use |
|---|---|
| to read the input only | `IoOptions.inputOnly(heartbeatPoint, inputPoint, inputSize)` |
| to listen to data that another controller already causes | `IoOptions.listenOnly(heartbeatPoint, inputPoint, inputSize)` |
| multicast input data | `multicast(true)` |
| to send configuration data | `configuration(instance, data)` |

## Check that you reach the expected device

Add the electronic key of the device to the options. The device refuses the connection when it is another one.

```java
IoOptions keyed = IoOptions.exclusiveOwner(150, 32, 100, 32)
        .electronicKey(new CipPath.ElectronicKey(vendorId, deviceType, productCode, major, minor, false))
        .build();
```

If the device refuses the key, the exception message says what to change. See
[../reference/configuration.md](../reference/configuration.md#electronic-keys).

## When no input arrives

- A firewall on this host blocks UDP port 2222.
- For multicast, the network does not forward the group to this host.
- The device has a run/idle header in its input: set `runIdleHeader(true, true)`.
