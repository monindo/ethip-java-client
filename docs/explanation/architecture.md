# Architecture of the client

Explanation. A code tour for people who want to change the library or understand its behaviour.

## Three libraries

```text
ethip-client ---> ethip-common <--- ethip-server
```

`ethip-common` holds the value types, the wire codecs and the TCP and UDP transport. `ethip-client` is the
originator. `ethip-server` is the target. The client and the server never depend on each other. The library has no
runtime dependency outside these three.

## Packages

| Package | Exported | Holds |
|---|---|---|
| `com.monindo.protocol.ethip.client` | yes | `EthipClient`, connections, options and limits |
| `com.monindo.protocol.ethip.client.logix` | yes | `LogixClient`, tag list and templates |
| `com.monindo.protocol.ethip.client.pccc` | yes | `PcccClient` and data file addresses |
| `com.monindo.protocol.ethip.client.internal` | no | sessions, pending requests, I/O engine, discovery |
| `com.monindo.protocol.ethip.codec` (common) | to client and server only | encapsulation, CPF, paths, Connection Manager, I/O datagrams, tags |
| `com.monindo.protocol.ethip.transport` (common) | to client and server only | the event loop, framed TCP, UDP |

The module descriptor enforces this: a test fails when a package is exported without a decision.

## Threads

There are two threads for each client:

- `ethip-client-io`: one event loop. It does all network input and output and all protocol state. Only this thread
  touches sessions and connections, so they need no lock.
- `ethip-client-callback`: completes the returned stages and runs your listener. You can give your own executor with
  `callbackExecutor`.

The public methods hand their work to the event loop. That is why a method returns a `CompletionStage`.

Never block the callback thread with another request that you wait for: the completion that you wait for needs that
same thread.

## The life of a request

1. A public method builds a `ServiceRequest` and encodes it into a Message Router request. With a route, it wraps it
   in Unconnected_Send.
2. The `Session` of the target address puts it in a queue, with a timer of `requestTimeout`. A full queue fails at
   once with `OverloadException`.
3. Without a TCP connection, the session connects and registers. Then it sends the queue, at most
   `requestsInFlightPerConnection` at a time (1 by default).
4. Each reply is matched by command, session handle, sender context and service. A reply that matches nothing is
   dropped with a `SECURITY_UNMATCHED` event.
5. The result completes the stage on the callback thread.

A request that is sent and times out closes the TCP connection. This changes the *generation* of the session. A
class 3 connection remembers its generation and fails on the next use.

A retry happens only for services that read, and only after a timeout or a lost connection.

## I/O

`IoEngine` owns one UDP socket on port 2222, opened by the first I/O connection. Each `Link` has a cycle that sends
and a watchdog that each accepted datagram restarts. Datagrams are matched by connection id and source address, then
by size and sequence number. Changes are handed to the callback thread; several changes merge into one call.

## Bounds

Every table and queue that the network can fill has a bound: targets (64), queue, reassembly, tag list, templates and
discovery entries. See [configuration](../reference/configuration.md#limits).

## Tests

| Kind | Where | What |
|---|---|---|
| Unit and behaviour | `src/test/java/com/monindo/protocol/ethip/client` | the client against `FakeDevice`, a scripted device on the loopback |
| Examples | the `docs.examples` test package | every Java block of the documentation |
| Documentation | `DocsConsistencyTest` | links, indexes, and that each block of code is an example |
| Module | `ModuleDescriptorTest` | what is exported |

No test needs a network. `FakeDevice` can change or drop any reply, to play a faulty device.

## Add a CIP service: an example

Say that you want a method for the service `Reset` of the Identity object.

1. Decide if it needs a method at all. `send` with a `ServiceRequest` already does it.
2. Add the method to `EthipClient`. Build a `ServiceRequest` with the service code and the path, and call `send`.
   Return a `CompletionStage`, and fail through `requireSuccess`.
3. It changes the device, so do not add its service code to the set of services that are retried.
4. Put new decoding in the codec package of `ethip-common`. Check each length before you read, and fail with
   `MalformedMessageException`.
5. Add a test with `FakeDevice`: success, a CIP error, and a reply that does not decode.
6. Document it: the [supported services](../reference/supported-services.md), and a how-to if users need one.

To build the library or report a bug, read [CONTRIBUTING.md](../../CONTRIBUTING.md).
