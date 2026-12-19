# Read and write Logix tags

How-to guide. You need the address of the controller and its slot. New to the library? Do
[First steps](../tutorials/first-steps.md) first.

## Connect

```java
EthipClient client = EthipClient.builder()
        .anomalyReports(true)
        .originator(vendorId, serialNumber)
        .build();
client.connect();
LogixClient logix = client.logix(EthipTarget.logix("192.0.2.10", 0));
```

For a device that has no backplane, use `EthipTarget.of(host)`.

## Read

```java
TagValue one = logix.readTag("Counter").toCompletableFuture().join();
TagValue part = logix.readTag(new TagName("Samples"), 100).toCompletableFuture().join();
List<TagResult> many = logix.readTags(List.of(new TagName("Flags"), new TagName("Pump.Speed")))
        .toCompletableFuture().join();
```

The client reads large values in fragments. `readTags` groups several reads in one packet. Each result holds a
value or a failure.

## Write

Only the write methods change the device.

```java
logix.writeTag(new TagName("Setpoint"), TagValue.of(CipType.DINT, 1500)).toCompletableFuture().join();
```

Give the type of the tag. The device refuses another type. The client never repeats a write.

## List tags and structures

```java
for (TagInfo tag : logix.listTags().toCompletableFuture().join()) {
    if (tag.isStructure()) {
        Template template = logix.readTemplate(tag.templateId().orElseThrow()).toCompletableFuture().join();
    }
}
```

The list holds controller-scope tags. Module tags and system tags are not in the list. For program-scope tags, see
[List the tags of a program](#list-the-tags-of-a-program).

`listTags()` leaves out the tags of built-in structures, for example `STRING`, `TIMER` and `COUNTER`. To include
them, call `listTags(StructureTags.ALL)`. The list can then hold tags that no user created. To decode
structure values, see [Read structures](read-structures.md).

## List the tags of a program

> **Not official, but existing practice.** Rockwell does not document how to list program-scope tags. Its data access
> manual says that you cannot access them directly. Other client libraries list and access them as shown here. This
> library has tested it on a simulated device only, not on a real controller.

```java
for (String program : logix.listPrograms().toCompletableFuture().join()) {
    for (ProgramTag tag : logix.listProgramTags(program).toCompletableFuture().join()) {
        System.out.println(tag.tagName());
    }
}
```

`tagName()` gives the full name, for example `Program:Main.Count`. Use it to read and write the tag. A `ProgramTag`
has no symbol instance: access a program tag by its name only.

## Address a tag by symbol instance

A controller from version 21 also accepts the symbol instance of a tag in place of its name. The tag list gives the
instance of each controller-scope tag.

```java
TagInfo counter = logix.listTags().toCompletableFuture().join().stream()
        .filter(t -> t.name().equals("Counter")).findFirst().orElseThrow();
SymbolInstance address = SymbolInstance.of(counter.instanceId());
TagValue value = logix.readTag(address, 1).toCompletableFuture().join();
logix.writeTag(address, value).toCompletableFuture().join();
```

To address an array element or a structure member, add `element(index)` or `member(name)` to the address. Read the
tag list again after a program change. Some devices do not support this address form.

## Handle failures

A failed operation completes with an `EthipException`. With `join()`, it is the cause of a `CompletionException`.
A `CipException` holds the status that the device sent. Do the write again only after you read the tag. See
[Handle errors](handle-errors.md).

## Close

```java
client.close();
```

`close` fails the requests that wait and releases the sockets and the thread.
