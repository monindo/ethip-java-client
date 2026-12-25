# First steps: talk to a device

Tutorial. In about 20 minutes you connect to a device, ask who it is, read an attribute, and read and write a tag.

## What you learn

- What an EtherNet/IP *originator* does.
- How to create, connect and close a client.
- The difference between an *attribute* and a *tag*.
- What a failure looks like.

You do not need to know EtherNet/IP. Each step explains what happens on the network. For the full story, read
[EtherNet/IP and CIP](../explanation/ethernet-ip-and-cip.md) afterwards.

## Before you start

You need:

- JDK 21 or later and Maven 3.9 or later.
- A device that you own and that you may write to. Do not use production equipment.

If you have no device, run a simulated one on your computer. Follow the first server tutorial of ethip-server. It
serves the tags that this page uses, on `127.0.0.1`.

## Step 1: add the library

Add the Maven repository of Monindo to the `pom.xml` of your project:

```xml
<repositories>
    <repository>
        <id>monindo</id>
        <url>https://maven.monindo.com</url>
    </repository>
</repositories>
```

Then add the dependency:

```xml
<dependency>
    <groupId>com.monindo.protocol</groupId>
    <artifactId>ethip-client</artifactId>
    <version>0.2.0</version>
</dependency>
```

## Step 2: create a client

```java
import com.monindo.protocol.ethip.client.EthipClient;
import com.monindo.protocol.ethip.client.EthipTarget;

EthipClient client = EthipClient.builder()
        .anomalyReports(true)
        .originator(vendorId, serialNumber)
        .build();
client.connect();
EthipTarget target = EthipTarget.of("127.0.0.1");
```

Three words to know:

- **Originator**: the side that asks. This library is an originator.
- **Target**: the device that answers. `EthipTarget` holds its address and the route to it.
- **Vendor id**: a number that ODVA gives to each maker of devices. `vendorId` is yours. `serialNumber` is any
  number that is unique among your applications. The library has no default for either.

`anomalyReports(true)` asks the client to log a report line when a device does not follow the protocol. You can
paste the line into an issue: see [report a protocol anomaly](../how-to/report-a-protocol-anomaly.md).

`connect` starts the client. It does not open a socket yet. The first request does.

## Step 3: ask the device who it is

```java
DeviceIdentity identity = client.identify(target).toCompletableFuture().join();
System.out.println(identity.productName() + " revision "
        + identity.revisionMajor() + "." + identity.revisionMinor());
```

Output similar to:

```text
My device revision 1.0
```

Every operation returns a `CompletionStage`. It completes later, on a thread of the client. `join()` waits for it.
This keeps the tutorial short. Real programs can compose the stages instead: see
[Use the asynchronous API](../how-to/use-the-async-api.md).

**On the network.** The client opens TCP port 44818 and registers a *session*. Then it sends `ListIdentity`. The
reply holds the vendor id, the device type, the product code, the revision, the serial number and the name.

## Step 4: read an attribute

CIP describes a device as *objects*. Each object has a **class** (what kind it is), an **instance** (which one) and
**attributes** (its values). Every device has the Identity object, class 1, instance 1. Its attribute 1 is the
vendor id and its attribute 7 is the product name.

```java
CipData vendor = client.getAttribute(target, new ClassId(1), new InstanceId(1), new AttributeId(1))
        .toCompletableFuture().join();
System.out.println("vendor id " + vendor.unsigned(0, 2));
```

Output similar to:

```text
vendor id 65535
```

`CipData` is a run of bytes. CIP sends numbers with the low byte first. `unsigned(0, 2)` reads the 2 bytes at
offset 0 as one number.

**On the network.** The client sends the service `Get_Attribute_Single` (number `0x0E`) with the path
*class 1, instance 1, attribute 1*. The device answers with a status and the bytes of the value.

## Step 5: read a tag

A Logix controller also gives its variables a *name*. Such a variable is a **tag**. You read it by name, not by
class and instance.

```java
LogixClient logix = client.logix(target);
TagValue counter = logix.readTag("Counter").toCompletableFuture().join();
CipValue.Integral number = (CipValue.Integral) counter.elements().get(0);
System.out.println("Counter = " + number.value() + " (" + number.type() + ")");
```

Output similar to:

```text
Counter = 42 (DINT)
```

A `TagValue` holds one or more elements of one type. `DINT` is a signed 32-bit integer. See
[Logix tags](../explanation/logix-tags.md) for the other types.

For a controller in a chassis, give the slot of the processor: `EthipTarget.logix(host, slot)`. The client then
asks the network module to forward each request to that slot.

## Step 6: write a tag

Read methods never change a device. Methods with `write` in their name do.

```java
logix.writeTag(new TagName("Counter"), TagValue.of(CipType.DINT, 43))
        .toCompletableFuture().join();
```

Give the type of the tag. The device refuses another type. The client never sends a write twice, even after a
timeout, because the device may have done it the first time.

The ethip-server tutorial allows writes to `Counter` only. Real controllers can also refuse a write: a key switch,
an access rule or a tag that is constant.

## Step 7: see a failure

Ask for a tag that does not exist:

```java
try {
    logix.readTag("NoSuchTag").toCompletableFuture().join();
} catch (CompletionException e) {
    CipException refusal = (CipException) e.getCause();
    System.out.println("status 0x" + Integer.toHexString(refusal.status().general()));
}
```

The device answered, and said no. The **general status** says why. `0x4` and `0x5` mean that the device cannot
follow the path, so it has no such tag. [Status codes](../reference/status-codes.md) lists the others.

With `join()`, a failure is the cause of a `CompletionException`. All failures are `EthipException`. See
[Handle errors](../how-to/handle-errors.md).

## Step 8: close

```java
client.close();
```

`close` fails the requests that wait, and releases the sockets and the threads. `EthipClient` is
`AutoCloseable`, so you can use it in a `try` statement too.

## Check what you know

1. Who is the originator in this tutorial?
2. What are the three parts of the address of an attribute?
3. Why does the client not repeat a write after a timeout?

Answers: your program; class, instance and attribute; because the device may have executed the first one.

## Next steps

- Exchange data many times a second: [First I/O connection](first-io-connection.md).
- Understand the bytes: [EtherNet/IP and CIP](../explanation/ethernet-ip-and-cip.md).
- Do one task: the [how-to guides](../README.md#how-to-guides).
