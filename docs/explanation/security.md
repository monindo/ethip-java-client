# Security of ethip-client

Explanation. What the protocol cannot protect, what the client does about it, and what you must do.

## The protocol trusts the network

EtherNet/IP has no password, no signature and no encryption. The target cannot know who you are. You cannot know
that the answer comes from the device. A host on the same network can read the traffic, change it, and answer in
place of a device. UDP discovery replies can come from any host.

So treat a discovered device as a **claim**. Check its identity, and use [electronic keys](../reference/configuration.md#electronic-keys)
when a wrong device would be dangerous. A key stops mistakes, not attackers: an attacker can copy an identity.

## What the client protects

The client treats every byte from the network as untrusted.

| Check | What it stops |
|---|---|
| Each length is checked before the client reads | a message that claims more data than it has, to crash or over-allocate |
| A reply must match peer, session, sender context and service | a stray or injected reply taken as the answer |
| Queues, fragments, tag lists and discovery results are bounded | a device that sends data without end to fill the memory |
| A request that times out closes its connection | a late reply taken for the next request |
| A reply with a list of items that does not decode closes its connection | a wrong length that corrupts the next messages |
| Multicast groups outside `239.0.0.0/8` are refused | a device that makes you join another group |
| The output address is the device itself, never one from the reply | a device that redirects your output data to a third host |
| Exception messages carry no bytes from the network | log injection |

A device that is silent, slow or hostile affects its own requests only.

## Writes are explicit

Reads never change a device. Only methods with `write`, `set` or `send` in their name, and I/O connections (see
[I/O connections](io.md)), can change it. The client never repeats a write after a timeout, because the device may
have executed it.

`send` is the generic escape: the request that you build can do anything that the device allows, including a Reset.

## What you must do

- Put controllers in a separate network zone. Filter TCP 44818 and UDP 2222 at the zone boundary.
- Do not expose these ports to an office network or to the Internet.
- Give the client only the rights that it needs on the controller.
- Treat tag names and device names as untrusted text before you show or store them.
- Choose I/O intervals that survive a pause of the Java virtual machine. Never use the library for a safety
  function.
