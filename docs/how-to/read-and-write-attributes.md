# Read and write attributes

How-to guide. Use the CIP object services to read and change the values of a device. You need the class, instance and
attribute numbers from the documentation of the device.

## Read one attribute

```java
CipData revision = client.getAttribute(target, new ClassId(1), new InstanceId(1), new AttributeId(4))
        .toCompletableFuture().join();
long major = revision.unsigned(0, 1);
long minor = revision.unsigned(1, 1);
```

## Read all attributes of an instance

```java
CipData all = client.getAllAttributes(target, new ClassId(1), new InstanceId(1))
        .toCompletableFuture().join();
```

The reply is one run of bytes. The documentation of the object gives the order and sizes.

## Read several attributes at once

Give the size of each value, because the reply does not say it.

```java
List<AttributeResult> results = client.getAttributeList(target, new ClassId(1), new InstanceId(1),
        List.of(new AttributeSpec(new AttributeId(1), 2), new AttributeSpec(new AttributeId(2), 2)))
        .toCompletableFuture().join();
for (AttributeResult result : results) {
    if (result.status() == 0) {
        System.out.println(result.attribute().value() + " = " + result.value().unsigned(0, 2));
    }
}
```

A device can refuse one attribute and answer the others. Check each `status`.

## Write an attribute

This changes the device.

```java
client.setAttribute(target, new ClassId(4), new InstanceId(150), new AttributeId(3),
        CipData.of(new byte[] {1, 0, 0, 0})).toCompletableFuture().join();
```

## Send any service

`send` gives you the CIP status as it is, without an exception.

```java
ServiceReply reply = client.send(target, new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
        CipPath.of(new ClassId(1), new InstanceId(1), new AttributeId(7)), CipData.empty()))
        .toCompletableFuture().join();
if (reply.status().isSuccess()) {
    System.out.println(reply.data().hex());
}
```

The request can change the device: check what the service does before you send it.

## Send several requests in one message

```java
ServiceRequest vendor = new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
        CipPath.of(new ClassId(1), new InstanceId(1), new AttributeId(1)), CipData.empty());
ServiceRequest type = new ServiceRequest(ServiceCode.GET_ATTRIBUTE_SINGLE,
        CipPath.of(new ClassId(1), new InstanceId(1), new AttributeId(2)), CipData.empty());
List<ServiceReply> replies = client.channel(target).sendAll(List.of(vendor, type))
        .toCompletableFuture().join();
```

The replies are in the order of the requests. Each has its own status.
