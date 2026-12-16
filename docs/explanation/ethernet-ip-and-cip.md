# EtherNet/IP and CIP, from the originator side

Explanation. This page explains the protocol that the client speaks, from the bottom up. Each section ends with the
part of the library that handles it.

## Two protocols, one stack

**CIP**, the Common Industrial Protocol, describes devices and the services that they offer. It does not depend on a
network. **EtherNet/IP** carries CIP over Ethernet, TCP and UDP. The *IP* stands for Industrial Protocol.

```text
+---------------------------------------------+
| your program                                |
+---------------------------------------------+
| CIP: objects, services, paths, connections  |
+---------------------------------------------+
| CPF: items inside a message                 |
+---------------------------------------------+
| encapsulation: 24-byte header, sessions     |
+---------------------+-----------------------+
| TCP port 44818      | UDP ports 44818, 2222 |
+---------------------+-----------------------+
```

The client uses TCP 44818 for requests and replies. It uses UDP 44818 for discovery and UDP 2222 for I/O data.

All numbers in EtherNet/IP and CIP are sent with the low byte first (little-endian).

## The roles

- The **originator** opens sessions and connections, and sends requests. This library is an originator.
- The **target** answers. A controller, a drive or an I/O block is a target.
- In cyclic I/O, the originator is often called the *scanner* and the target the *adapter*.

## Encapsulation: the envelope

Each TCP message starts with a header of 24 bytes:

| Offset | Size | Field | Meaning |
|---|---|---|---|
| 0 | 2 | command | what the message is, for example `0x006F` |
| 2 | 2 | length | number of bytes after the header |
| 4 | 4 | session handle | the session that the message belongs to |
| 8 | 4 | status | 0 in a request; an error in a reply |
| 12 | 8 | sender context | chosen by the sender, copied into the reply |
| 20 | 4 | options | 0 |

The commands that you meet:

| Command | Name | Use |
|---|---|---|
| `0x0063` | ListIdentity | who are you? Works over UDP too |
| `0x0065` | RegisterSession | open a session |
| `0x0066` | UnRegisterSession | close a session |
| `0x006F` | SendRRData | one unconnected request and its reply |
| `0x0070` | SendUnitData | a message on an existing connection |

In this library: the session, its sender contexts and its queue are inside the client. You see them only through
`EthipClient.statistics()` and the diagnostic events.

## Sessions

Before most requests, the originator sends `RegisterSession`. The target answers with a **session handle**, which
the originator copies into every later message. The session lives as long as the TCP connection.

The client opens a session when you send the first request to an address. It keeps it for the next requests. If the
connection drops, the next request opens a new one. A request that gets no reply in time closes the connection,
because a late reply could be taken for the answer to another request. A reply with a list of items that does not
decode also closes the connection. Its length can be wrong, and then the client cannot find the start of the next
message.

## CPF: the items

The data of `SendRRData` and `SendUnitData` uses the **Common Packet Format**. After 4 bytes for the interface
handle (0, which means CIP) and 2 bytes for a timeout, comes a list of items. Each item has a type, a length and
data.

| Item type | Holds |
|---|---|
| `0x0000` | nothing (the address of an unconnected message) |
| `0x00B2` | the CIP request or reply of an unconnected message |
| `0x00A1` | the connection id of a connected message |
| `0x00B1` | a sequence number, then the CIP request or reply |
| `0x8002` | the connection id and sequence number of an I/O datagram |

## The object model

CIP describes a device as a set of objects. Think of classes and objects in Java:

- A **class** is a kind of object. Class 1 is Identity, class 4 is Assembly, class 6 is the Connection Manager.
- An **instance** is one object of the class. Instance 1 is often the only one.
- An **attribute** is a value of the object.
- A **service** is an operation, for example `Get_Attribute_Single` (`0x0E`) or `Set_Attribute_Single` (`0x10`).

The Identity object of every device has these attributes:

| Attribute | Value | Size in bytes |
|---|---|---|
| 1 | vendor id | 2 |
| 2 | device type | 2 |
| 3 | product code | 2 |
| 4 | revision: major, then minor | 1 + 1 |
| 5 | status | 2 |
| 6 | serial number | 4 |
| 7 | product name: length, then characters | 1 + n |

In this library: `ClassId`, `InstanceId`, `AttributeId` and `ServiceCode`.

## Paths

A request says *what it means* with an **EPATH**: a list of segments. Each segment names one step. The most common
ones are *logical* segments:

| First byte | Segment | Example |
|---|---|---|
| `0x20` | class, 8-bit | `20 01`: class 1 |
| `0x24` | instance, 8-bit | `24 01`: instance 1 |
| `0x30` | attribute, 8-bit | `30 07`: attribute 7 |
| `0x28` | member, 8-bit | `28 03`: element 3 of an array |
| `0x91` | symbol | `91 07`, then `Counter`, then a padding byte |

A larger number uses the 16-bit form of the segment: `21 00 2C 01` is class 300. A *port* segment names a way out
of a device, and an *electronic key* segment names the device that you expect.

In this library: `CipPath` and its segment records. `TagName.segments()` turns `Motor[2].Speed` into symbol and
member segments.

## A request and a reply

Inside the CPF item, the **Message Router** request is small:

```text
service (1) | path size in 16-bit words (1) | path | data
```

The reply copies the service with its highest bit set, the *reply bit*:

```text
service + 0x80 (1) | 0 (1) | general status (1) | size of extended status in words (1) | extended status | data
```

A general status of 0 is success. Another value says what went wrong, and the extended status can add detail. See
[status codes](../reference/status-codes.md).

In this library: `ServiceRequest` and `ServiceReply`. A failed status becomes a `CipException`.

## One exchange, byte by byte

Your program calls `getAttribute(target, new ClassId(1), new InstanceId(1), new AttributeId(1))`. First, the client
registers a session (numbers in hexadecimal):

```text
65 00 04 00  00 00 00 00  00 00 00 00  00 00 00 00  00 00 00 00  00 00 00 00
command len  session      status       sender context           options
01 00 00 00
protocol version 1, options 0
```

The target replies with the same message and a session handle, here `0x1234`. Then the client asks:

```text
6f 00 18 00  34 12 00 00  00 00 00 00  01 00 00 00 00 00 00 00  00 00 00 00
SendRRData, 24 bytes of data, session 0x1234, sender context 1
00 00 00 00  0a 00        interface handle 0, timeout 10 s
02 00                     two CPF items
00 00 00 00               item 1: null address
b2 00 08 00               item 2: unconnected data, 8 bytes
0e 03                     Get_Attribute_Single, path of 3 words
20 01 24 01 30 01         class 1, instance 1, attribute 1
```

The reply, when the vendor id of the device is 1:

```text
6f 00 16 00  34 12 00 00  00 00 00 00  01 00 00 00 00 00 00 00  00 00 00 00
00 00 00 00  00 00  02 00   interface handle 0, timeout 0 (the client ignores it), two CPF items
00 00 00 00
b2 00 06 00
8e 00 00 00               reply to 0x0e, status 0 (success), no extended status
01 00                     the value: vendor id 1
```

Every number is little-endian: `01 00` is 1.

## Unconnected and connected messages

The exchange above is **unconnected**: each request stands alone, in `SendRRData`.

A **class 3 connection** is different. The originator first asks the Connection Manager for a connection with
`Forward_Open`. Both sides reserve resources and agree on a size. Then messages go in `SendUnitData` with the
connection id and a sequence number. It costs more to open, and it can carry larger messages. See
[Use a class 3 connection](../how-to/use-a-class3-connection.md).

A **class 1 connection** carries cyclic I/O data over UDP, without requests. See [I/O connections](io.md).

## Routing

A controller often sits in a chassis, behind a network module. The request must say: *from the module, go to the
processor in slot 0*. A **route** is a list of port segments. For a backplane, the port is 1 and the link is the
slot number.

The client wraps a routed request in `Unconnected_Send` (service `0x52` of the Connection Manager). The module
unwraps it and forwards it.

In this library: `Route.backplane(slot)` and `EthipTarget.logix(host, slot)`.

## Several requests in one

The **Multiple Service Packet** (service `0x0A` of the Message Router) holds several requests in one message. Each
one has its own status. It saves round trips.

In this library: `MessageChannel.sendAll` and `LogixClient.readTags`.

## Security

Nothing above authenticates anybody. There is no password, no signature and no encryption. A host that can reach the
device can read it, and write it if the device allows. Read [Security](security.md).

## Where to go next

- [Logix tags](logix-tags.md): the services that controllers add for named variables.
- [I/O connections](io.md): cyclic data.
- [Architecture](architecture.md): how the library implements all this.
