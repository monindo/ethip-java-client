# First I/O connection

Tutorial. In about 20 minutes you exchange cyclic data with an I/O device, switch it to run, and see what happens
when the connection dies.

## What you learn

- The difference between an *explicit message* and an *I/O connection*.
- What an assembly, a connection point and a packet interval are.
- What run and idle mean.
- What your program must do when a connection ends.

Do [First steps](first-steps.md) first.

## Explicit messages and I/O connections

In [First steps](first-steps.md), you asked and the device answered. These are **explicit messages**. They are good
for settings and for occasional values.

A sensor or a drive must exchange data many times a second. For this, both sides agree once on *what* to send and
*how often*. Then each side sends its data on its own, without a request. This is an **I/O connection**, also called
*implicit messaging* or *class 1*. It uses UDP port 2222.

## Before you start

- Use an isolated network. I/O data has no authentication and no encryption.
- Allow UDP port 2222 from the device to your computer. Only one program on the computer can use that port.
- Read the *connection points* and *data sizes* of your device in its documentation or its EDS file.
- Make sure that no controller owns the outputs of the device.

A simulated device also works: the ethip-server tutorial for I/O offers output point 150 (32 bytes) and input
point 100 (32 bytes), with configuration instance 151. Run it on another computer: one computer cannot use port
2222 twice.

## Step 1: describe the connection

A device groups its data into **assemblies**: one block of bytes for the outputs, one for the inputs. Each block
has a number, the **connection point**. You write to the output point and read from the input point.

```java
IoOptions options = IoOptions.exclusiveOwner(150, 32, 100, 32)
        .intervals(Duration.ofMillis(100), Duration.ofMillis(100))
        .build();
```

The arguments are the output point, its size in bytes, the input point and its size. **Exclusive owner** means that
you alone control the outputs. The two intervals say how often each side sends: here, ten times a second.

A short interval loads the network and your computer. Start with a slow one.

## Step 2: listen

```java
IoListener listener = new IoListener() {
    @Override
    public void inputChanged(CipData data, boolean run) {
        System.out.println("input " + data.hex() + (run ? "" : " (idle)"));
    }

    @Override
    public void ended(String reason) {
        System.out.println("connection ended: " + reason);
    }
};
```

`inputChanged` runs when the data changes, not for every datagram. If your method is slow, it gets the newest data
and not every step. `ended` runs once, when the connection stops for any reason.

Keep these methods short. They run on the callback thread of the client.

## Step 3: open the connection

Name your device. Use its address:

```java
EthipTarget target = EthipTarget.of("192.0.2.10");
```

Then open the connection:

```java
IoConnection io = client.openIo(target, options, listener)
        .toCompletableFuture().join();
```

`client` is a client that you created as in [First steps](first-steps.md). Output similar to:

```text
input 0000000000000000000000000000000000000000000000000000000000000000
```

**On the network.** The client sends a `Forward_Open` request over TCP. The request gives the connection points,
the sizes and the intervals. The device reserves resources and answers with the *connection ids*. From then on,
both sides send UDP datagrams. See [I/O connections](../explanation/io.md) for the details.

## Step 4: send outputs, then run

A connection starts in **idle**. In idle, the device receives your data but must not act on it.

```java
byte[] outputs = new byte[32];
outputs[0] = 1;
io.output(CipData.of(outputs));
io.run(true);
```

`output` replaces the block that the client sends at the next interval. The size must match the size of the
connection. `run(true)` tells the device to apply the data.

This two-step start is important. Set safe outputs first. Only then switch to run.

## Step 5: let it die, and see

Unplug the network cable of the device, or stop the simulated device. After a moment:

```text
connection ended: timed out
```

Neither side told the other. Each side waits for data. If none comes for 16 packet intervals by default, the
connection is dead. With 100 ms, that is 1.6 s.

The client does not open the connection again. Your program decides what to do:

1. Put your process in its safe state in `ended`.
2. Find the cause.
3. Open a new connection.

The device applies its own rule for its outputs when the connection dies. Read its documentation.

## Step 6: close

```java
io.close();
client.close();
```

`close` sends a `Forward_Close`, so that the device frees the connection at once.

## Check what you know

1. Why does the connection start in idle?
2. Who opens the connection again after a timeout?
3. How long can a device be silent with a 20 ms interval and the default multiplier?

Answers: so that nothing happens before your program says so; your program; 16 × 20 ms = 320 ms.

## Next steps

- [I/O connections](../explanation/io.md): ownership, multicast, timeouts and sequence numbers.
- [Run an I/O connection](../how-to/run-io.md): other connection types and troubleshooting.
