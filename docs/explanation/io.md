# I/O connections of ethip-client

Explanation. How cyclic (class 1) connections work, and what the client does with them. For a first try, do
[First I/O connection](../tutorials/first-io-connection.md).

## The life of a connection

```text
originator (client)                              target (device)
        |                                              |
        |--- Forward_Open (TCP) ---------------------->|  reserves resources
        |<-- reply: connection ids, granted intervals -|
        |                                              |
        |--- output datagram (UDP 2222) -------------->|  every output interval
        |<-- input datagram (UDP 2222) ----------------|  every input interval
        |            ...                               |
        |--- Forward_Close (TCP) --------------------->|  frees resources
```

The data streams are independent. Neither datagram answers the other.

## What Forward_Open carries

| Field | Meaning |
|---|---|
| Connection ids | which datagrams belong to this connection, one id for each direction |
| Triad | connection serial number, your vendor id and your serial number: it names the connection |
| RPI, two of them | *requested packet interval*, one for each direction |
| Network parameters | the size and type (point-to-point or multicast) and priority of each direction |
| Timeout multiplier | how many silent intervals end the connection |
| Connection path | an electronic key if set, the Assembly class, and the connection points |

The **O→T** direction goes from the originator to the target: it carries your outputs. **T→O** goes from the target
to you: it carries the inputs. The target can grant other intervals than you asked for. `IoConnection` reports them.

## The connection types

| Type | Writes outputs | Sends | Use it to |
|---|---|---|---|
| Exclusive owner | yes | output data | control the device |
| Input only | no | a heartbeat | read the inputs without control |
| Listen only | no | a heartbeat | listen to data that another owner already causes (multicast) |

Only one exclusive owner holds the outputs. A second one gets a refusal. A *heartbeat point* is a connection point
with no data: the datagrams only say *I am alive*.

## What a datagram holds

```text
item 0x8002: connection id (4), sequence number (4)
item 0x00B1: CIP sequence count (2), run/idle header (4, if used), data
```

The sequence number grows with each datagram. The client drops a datagram that is not newer than the last one, so a
delayed or duplicated datagram cannot bring back old data.

## Run and idle

With each datagram, the client sends the run/idle flag in a header of 4 bytes. A connection starts in idle, so that
nothing happens at the device before the application says so. In idle, the device keeps or clears its outputs as its
own design says.

The default for an exclusive owner is a header on the outputs and none on the inputs. A device can differ:
`runIdleHeader(output, input)` changes it. A wrong choice gives a data-size error.

## Timeouts

Each side ends the connection when the other side is silent for the timeout:

```text
timeout = packet interval × 4 × 2^multiplier
```

The default multiplier is 2, so the factor is 16. With an input interval of 20 ms, the client gives up after 320 ms.
The multiplier 0 gives 4 intervals, 7 gives 512.

Before the first datagram of the device, the client waits at least one second. After a timeout, the client calls
`IoListener.ended`, asks the device to close and stops sending. It does not open the connection again.

## Callbacks

`inputChanged` runs when the input data or the run state changes. If your listener is slow, the client gives it the
newest data and skips the ones between. `IoConnection.input()` gives the last data at any time.

## Multicast

With multicast input, the device sends to a group that several listeners share. The client joins only groups in
`239.0.0.0/8`. It never follows another address of the reply: a device cannot make the client send data somewhere
else.

## What the client accepts

The client accepts a datagram only with the right connection id, from the address of the device, with the exact size
and a newer sequence number. An attacker on the same network can still forge a datagram.

## Not real time

The client runs on a general-purpose operating system and a Java virtual machine. A garbage collection or a busy
processor delays datagrams. Choose intervals and a timeout multiplier that survive such a delay. Do not use these
connections for a safety function.
