# Services of ethip-client

Reference. See also [status codes](status-codes.md) and [EtherNet/IP and CIP](../explanation/ethernet-ip-and-cip.md).

## Encapsulation

ListIdentity (TCP and UDP), RegisterSession, UnRegisterSession, SendRRData, SendUnitData.

## CIP

| Service | API |
|---|---|
| Get_Attribute_Single, Get_Attributes_All, Get_Attribute_List | `getAttribute`, `getAllAttributes`, `getAttributeList` |
| Set_Attribute_Single | `setAttribute` |
| any service | `send` with a `ServiceRequest` |
| Multiple Service Packet | `MessageChannel.sendAll`, `LogixClient.readTags` |
| Unconnected_Send | used when the target has a route |
| Forward_Open, Large_Forward_Open, Forward_Close (class 3) | `openConnection`, `CipConnection.close` |
| Forward_Open, Large_Forward_Open, Forward_Close (class 1, I/O) | `openIo`, `IoConnection.close` |

## Logix

Read Tag, Read Tag Fragmented, Write Tag, Write Tag Fragmented, Read Modify Write Tag, tag list, structure
templates, and the change object for tag-list changes.

The list of programs and of their tags is not official, but existing practice. See
[Logix tags](../explanation/logix-tags.md#program-scope-tags).

| Tag address | API | Services |
|---|---|---|
| name (`TagName`) | all tag methods | all tag services |
| symbol instance (`SymbolInstance`) | `readTag`, `writeTag`, `writeStructures` | Read Tag, Write Tag, and their fragmented forms |

## PCCC (Execute PCCC, class 0x67)

| Command | API | Controllers |
|---|---|---|
| typed logical read and write, three address fields (0xA2, 0xAA) | `read`, `write`, `readStrings`, `writeStrings` | SLC 500, MicroLogix |
| word range read and write (0x01, 0x00) | `readPlc5Words`, `writePlc5Words` | PLC-5 |
| typed read and write, `SINT`, `INT`, `DINT`, `REAL`, bit words (0x68, 0x67) | `readPlc5Typed`, `writePlc5Typed` | PLC-5 |
| typed read and write of strings (0x68, 0x67) | `readPlc5TypedStrings`, `writePlc5TypedStrings` | PLC-5 |

One call is one message, with at most 244 octets of data. All rows are checked against one third-party simulator
only, not against a physical controller. `SINT` values are not checked at all. The character order
of strings is not confirmed. See
[../how-to/read-pccc.md](../how-to/read-pccc.md).

## I/O connections (class 1, UDP port 2222)

Exclusive owner, input-only and listen-only, cyclic, unicast or multicast input, with configuration data. See
[../how-to/run-io.md](../how-to/run-io.md).

## Not implemented

Class 0 connections, redundant owners, I/O through a route, CIP Sync and CIP Security. From PCCC: timer, counter,
control and status files, bit writes, Read Modify Write, PLC-2 commands and
transfers over several packets.

## Strictness

The client refuses a reply that does not match its request. This includes a reply whose service code does not have
the reply bit. A few simulators send such replies. To accept them, see
[configuration.md](configuration.md).
