# Configuration of ethip-client

Reference. See also [how to troubleshoot](../how-to/troubleshoot.md).

## Builder

| Method | Default | Meaning |
|---|---|---|
| `originator(vendor, serial)` | none, required for connections and PCCC | identifies this client in Forward_Open and Execute PCCC |
| `limits(ClientLimits)` | `ClientLimits.defaults()` | bounds, see below |
| `retries(count)` | 0 (maximum 5) | extra attempts for requests that only read; PCCC requests are never retried |
| `acceptRepliesWithoutReplyBit(accept)` | false | accepts CIP replies that do not have the reply bit, see the warning below |
| `callbackExecutor(executor)` | an executor that the client owns | runs the completion of requests |
| `diagnostics(listener)` | none | receives diagnostic events |
| `anomalyReports(enabled)` | false | logs a report line when a device does not follow the protocol, see [report a protocol anomaly](../how-to/report-a-protocol-anomaly.md) |

The client does not close an executor that the application gives.

## Replies without the reply bit

| Item | Value |
|---|---|
| Setting | `acceptRepliesWithoutReplyBit(true)` |
| Default | refused: the request fails with `MalformedMessageException` |
| Who needs it | a device that sends the request service code in its reply |
| Observed with | cipdip (commit `12c7397`), an open-source test tool, when it serves as a target |
| Why the default refuses | the reply bit (0x80) separates a reply from a request; a reply without it is malformed |

The exception message and a `SECURITY_MALFORMED` diagnostic name the setting.

**Warning.** The setting removes this check for all the devices of the client. Set it only for a device that you know
and cannot correct. Use a separate client for that device. The other checks on a reply stay: peer, session, context,
service and connection.

## Electronic keys

The client can put an electronic key in a connection request. The device then refuses the connection when it is not
the device that you expect: vendor id, device type, product code and revision. A field of the key that is 0 accepts
every value.

| Item | Value |
|---|---|
| Setting | `IoOptions.Builder.electronicKey(key)` for I/O, `ConnectionOptions.withKey(key)` for class 3 |
| Default | no key: the device does not check who you expect |
| Who needs it | a program that must not drive another device, for example after a device was replaced |
| Compatibility | `compatible` false: the revision must match. True: the device decides if it can stand in |

```java
DeviceIdentity found = client.identify(target).toCompletableFuture().join();
CipPath.ElectronicKey key = CipPath.ElectronicKey.of(found);
```

Store the key of the device that you set up. Do not read it again before each connection: it would then always match.

When a device refuses the key, the request fails with `CipException`. The message gives the key that the client sent
and what to change. A `SECURITY_REFUSED` diagnostic gives the reason.

| Extended status | Cause | What to change |
|---|---|---|
| 0x0114 | another vendor or product | the vendor id and product code of the key |
| 0x0115 | another device type | the device type of the key |
| 0x0116 | another revision | the revision of the key, 0 to accept every revision, or `compatible` |
| 0x0315 | the device does not read keys | send no key |

The client never removes or changes a key to make a connection work.

## Drops and the setting that changes them

The diagnostic event or the exception message names the setting.

| What the client drops or refuses | Setting |
|---|---|
| A reply without the reply bit | `acceptRepliesWithoutReplyBit` |
| A connection that the device refuses because of the electronic key | `IoOptions.Builder.electronicKey`, `ConnectionOptions.withKey` |
| A request when the queue of its target is full | `ClientLimits.queuedRequestsPerConnection` |
| A discovery answer beyond the bound | `ClientLimits.discoveryEntries` |
| A tag list beyond the bound | `ClientLimits.tagsPerBrowse` |
| A fragmented value beyond the bound | `ClientLimits.reassemblyOctets` |

## Limits

| `ClientLimits` component | Default |
|---|---|
| `requestsInFlightPerConnection` | 1 |
| `queuedRequestsPerConnection` | 64 |
| `requestTimeout` | 3 s |
| `reassemblyOctets` | 1 MiB |
| `tagsPerBrowse` | 10 000 |
| `cachedTemplates` | 1 000 |
| `discoveryEntries` | 1 024 |

A request beyond a full queue fails with `OverloadException`. A client serves at most 64 targets with `logix`, and 64 with
`pccc`.
Keep one request in flight unless the device is known to accept more.

## Connections

`ConnectionOptions` gives the size (default 500 octets), the packet interval, the timeout multiplier and, if you
want a fixed value, the serial number of a class 3 connection. `withKey` adds an electronic key. A size above 511 uses Large_Forward_Open. A device
that refuses it gets a Forward_Open with 504 octets.

## I/O connections

| `IoOptions` method | Default | Meaning |
|---|---|---|
| `exclusiveOwner(outputPoint, outputSize, inputPoint, inputSize)` | | writes the outputs and reads the inputs |
| `inputOnly(heartbeatPoint, inputPoint, inputSize)` | | reads the inputs |
| `listenOnly(heartbeatPoint, inputPoint, inputSize)` | multicast | listens to data that another connection causes |
| `electronicKey(key)` | no key | the device that the connection expects, see [Electronic keys](#electronic-keys) |
| `configuration(instance, data)` | no configuration | configuration instance, at most 400 octets, an even number |
| `intervals(output, input)` | 20 ms, 20 ms | packet intervals, 1 ms to 10 s |
| `timeoutMultiplier(n)` | 2 (16 intervals) | 0 to 7: 4, 8, 16, 32, 64, 128, 256 or 512 intervals |
| `runIdleHeader(output, input)` | true, false | where the data starts with the run/idle header |
| `multicast(on)` | false | asks for multicast input data |
| `priority(priority)` | `SCHEDULED` | CIP priority of the connection |

A data size is at most 1 400 octets. A connection above 511 octets uses Large_Forward_Open. The client opens UDP
port 2222 with the first I/O connection.
