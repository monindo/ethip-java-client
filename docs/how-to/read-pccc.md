# Read and write SLC, MicroLogix and PLC-5 data

How-to guide. You need the address of the controller. These controllers use PCCC commands, which the client sends
over CIP. New to the library? Do [First steps](../tutorials/first-steps.md) first.

The client is checked against one third-party simulator only. It is not tried on physical controllers. Test with
your controller before you rely on it.

## Connect

```java
EthipClient client = EthipClient.builder()
        .anomalyReports(true)
        .originator(vendorId, serialNumber)
        .build();
client.connect();
PcccClient pccc = client.pccc(EthipTarget.of("192.0.2.20"));
```

You must set `originator`: each request carries the vendor id and the serial number. For a controller behind a
backplane, use `EthipTarget.logix(host, slot)`.

## Read SLC 500 and MicroLogix files

```java
TagValue count = pccc.read("N7:0").toCompletableFuture().join();
TagValue levels = pccc.read(DataAddress.parse("F8:0"), 10).toCompletableFuture().join();
TagValue running = pccc.read("B3:0/5").toCompletableFuture().join();
List<String> names = pccc.readStrings(DataAddress.parse("ST9:0"), 2).toCompletableFuture().join();
```

| Address | File | Value type |
|---|---|---|
| `N7:0` | integer | `INT` |
| `F8:0` | floating point | `REAL` |
| `B3:0` | bit | `UINT` |
| `L19:0` | long integer | `DINT` |
| `ST9:0` | string | text, at most 82 characters |
| `B3:0/5` | one bit of an `N`, `B` or `L` element | `BOOL` |

The client does not read or write timer, counter, control or status files.

## Write SLC 500 and MicroLogix files

Only the write methods change the controller.

```java
pccc.write(DataAddress.parse("N7:2"), TagValue.of(CipType.INT, 1500)).toCompletableFuture().join();
pccc.writeStrings(DataAddress.parse("ST9:0"), List.of("hello")).toCompletableFuture().join();
```

Give the value type of the file. You cannot write one bit. To change a bit, read the word, change it and write it.
The controller program can change the word between your read and your write.

## Read and write PLC-5 words

```java
TagValue words = pccc.readPlc5Words(DataAddress.parse("N7:0"), 4).toCompletableFuture().join();
pccc.writePlc5Words(DataAddress.parse("N7:1"), TagValue.of(CipType.INT, 77)).toCompletableFuture().join();
```

The count is in 16-bit words, also for a file that holds larger elements. The values are `INT`.

## Read and write with the PLC-5 typed commands

```java
TagValue levels = pccc.readPlc5Typed(DataAddress.parse("N7:0"), 10).toCompletableFuture().join();
pccc.writePlc5Typed(DataAddress.parse("N7:0"), levels).toCompletableFuture().join();
```

The count is in elements. The reply gives the type: `SINT`, `INT`, `DINT` or `REAL`. Write values of the type of the
file. The controller can refuse another type.

For a `B` file, the values are `UINT`, one for each word. The simulator answers with a bit string.

To move strings, use the string methods of the typed commands. One call moves 1 or 2 strings.

```java
List<String> labels = pccc.readPlc5TypedStrings(DataAddress.parse("ST9:0"), 2).toCompletableFuture().join();
pccc.writePlc5TypedStrings(DataAddress.parse("ST9:0"), labels).toCompletableFuture().join();
```

Controller documentation gives the typed commands for numbers only. Expect a controller to refuse typed strings.

The typed methods are checked against one third-party simulator only, not against a physical controller. `SINT`
values are not checked at all.

## Check the character order of strings

The order of the characters in a string is not confirmed on a physical controller. The client swaps each pair of
characters on the wire, for SLC and PLC-5 string methods. The tested simulator returns the octets as written, so it
cannot show the order.

1. Put a known string in your controller with its programming tool.
2. Read the string with the client.
3. Compare the two strings. Do this before you write strings.

## Stay inside one message

One call is one request and one reply. It moves at most 244 octets. For example, one SLC read takes at most 122
integers, 61 floating point numbers or 2 strings. An SLC write takes a few elements less. A typed read or write takes
at most 117 integers, 58 floating point numbers or 2 strings. A larger call fails with
`IllegalArgumentException`, before anything is sent. To move more, use several calls. The controller can change the
data between the calls.

## Handle failures

A `PcccException` means that the controller refused the command. A `CipException` means that the device refused the
PCCC service, for example because it has no PCCC object.

```java
try {
    pccc.read("N9:0").toCompletableFuture().join();
} catch (CompletionException e) {
    if (e.getCause() instanceof PcccException refused) {
        System.out.println("status " + refused.status() + ", extended " + refused.extendedStatus());
    } else {
        throw e;
    }
}
```

See [PCCC status](../reference/status-codes.md#pccc-status) for the codes and
[Handle errors](handle-errors.md) for the other failures. The client never sends a PCCC request a second time, also
for a read.
