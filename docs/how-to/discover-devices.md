# Discover devices

How-to guide. Find the devices on a network and check what each one is.

## Before you start

- Use a network that you are allowed to scan.
- Allow UDP replies to your computer.

## Ask everyone

1. Choose the broadcast address of your network. Here it is `192.0.2.255`.
2. Choose how long to wait. One or two seconds is usual.

```java
InetSocketAddress broadcast = new InetSocketAddress("192.0.2.255", 44818);
```

3. Ask.

```java
List<DiscoveredDevice> devices = client.discover(broadcast,
        Duration.ofSeconds(2)).toCompletableFuture().join();
for (DiscoveredDevice device : devices) {
    DeviceIdentity id = device.identity();
    System.out.println(device.source().getAddress().getHostAddress() + " " + id.productName()
            + " vendor " + id.vendorId() + " serial " + id.serialNumber());
}
```

The window is at most one minute. The list holds at most `ClientLimits.discoveryEntries` devices.

## Ask one device

Give its address to `discover`, or use `identify` over TCP:

```java
DeviceIdentity identity = client.identify(target).toCompletableFuture().join();
```

## Do not trust an answer

Any host can answer a discovery, with any identity. Check the address and the serial number against your own list.
Do not send commands to a device only because it answered.

## When nothing answers

- A firewall blocks UDP replies.
- The broadcast address is wrong, or a router does not forward broadcasts.
- The device does not implement ListIdentity over UDP. Try `identify`.
