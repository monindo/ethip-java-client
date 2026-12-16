# Logix tags

Explanation. Logix controllers add services for *named* variables to CIP. This page explains how tags work, and why
the API has the shape that it has.

## A tag is a path

A CIP request names its target with a path. For a tag, the path holds **symbol segments**, not class and instance
numbers:

| Tag | Path |
|---|---|
| `Counter` | symbol `Counter` |
| `Pump.Speed` | symbol `Pump`, symbol `Speed` |
| `Samples[5]` | symbol `Samples`, member 5 |
| `Program:Main.Count` | symbol `Program:Main`, symbol `Count` |

`TagName` checks the syntax and builds the path. A `Program:` prefix names the scope of one program. Without it, the
tag is at controller scope.

From version 21, a controller also accepts the **symbol instance** of a tag: class `0x6B`, then the instance number
in place of the name. The path is short and has the same length for a long name. `SymbolInstance` builds it. The
instance numbers come from the tag list of the controller scope. A program change can change them.

## Types

| `CipType` | Java value | Size in bytes |
|---|---|---|
| `BOOL` | `CipValue.Bool` | 1 |
| `SINT`, `INT`, `DINT`, `LINT` | `CipValue.Integral` (signed) | 1, 2, 4, 8 |
| `USINT`, `UINT`, `UDINT`, `ULINT` | `CipValue.Integral` (unsigned) | 1, 2, 4, 8 |
| `REAL`, `LREAL` | `CipValue.Floating` | 4, 8 |
| `BYTE`, `WORD`, `DWORD`, `LWORD` | `CipValue.Integral` (bit strings) | 1, 2, 4, 8 |
| a structure | `CipValue.Structure` | its template says |

Controllers store a `BOOL` array as `DWORD` elements of 32 bits each. To read element 40 of a `BOOL` array, read
`DWORD` element 1 and test bit 8.

An `ULINT` above the range of `long` keeps the same bits and looks negative. Use `Long.toUnsignedString`.

## The services

| Service | Code | The client uses it for |
|---|---|---|
| Read Tag | `0x4C` | `readTag` |
| Write Tag | `0x4D` | `writeTag`, `writeStructures` |
| Read Modify Write Tag | `0x4E` | `readModifyWrite` |
| Read Tag Fragmented | `0x52` | large values |
| Write Tag Fragmented | `0x53` | large values |
| Get_Instance_Attribute_List | `0x55` | `listTags` |

## Large values travel in pieces

A message has a maximum size. An array of 1 000 `DINT` does not fit. The controller answers a Read Tag with what
fits and the status *partial transfer* (`0x06`). The client then asks for the rest with Read Tag Fragmented, giving
the offset that it already has. You get one `TagValue`.

A large write goes in fragments too. If one fragment fails, the controller keeps the fragments already written. A
tag can then hold a mix of old and new values.

A bound, `ClientLimits.reassemblyOctets` (1 MiB), stops a device that never ends its fragments.

## Several tags in one request

`readTags` puts several Read Tag requests in one Multiple Service Packet. One tag that does not exist gives one
failed `TagResult`, and the others still succeed.

## The tag list

`listTags` asks the Symbol object (class `0x6B`) for its instances, page by page. It keeps the tags at
controller scope. It leaves out system tags and module tags.

### Program-scope tags

Listing and accessing program-scope tags is **not official, but existing practice**. Rockwell does not document the
listing, and its data access manual says that program-scope tags cannot be accessed directly. Other client
libraries do both all the same. A controller or a firmware version can behave differently.

The controller list holds one entry `Program:<name>` for each program. `listPrograms` reads these names.
`listProgramTags` asks for the Symbol instances under the symbol `Program:<name>`. The instance numbers of this list
belong to the program. Thus a `ProgramTag` does not give them: `SymbolInstance` could then name a different tag.

The caller chooses the structure tags. By default, the list holds only user-defined structures. With
`StructureTags.ALL`, it also holds built-in structures, for example `STRING`, `TIMER` and `COUNTER`. The controller
does not say who created a tag, so this list can hold more than the user tags.

A `TagInfo` carries a *symbol type* word. It says if the tag is a structure, how many dimensions it has, and which
type or template it uses.

## Structures and templates

A structure (UDT) is described by a **template** (class `0x6C`): the name, the size and the members, each with its
type and offset. The client reads it with `readTemplate` and keeps a bounded number of templates.

A read of a structure tag returns a `CipValue.Structure`: a **structure handle** and the raw bytes. The handle is a
16-bit number that changes when the definition changes. The controller refuses a write whose handle does not match.
This protects you from writing an old layout into a new one.

The client does not decode the members for you. Use the offsets of the template. See
[Read structures](../how-to/read-structures.md).

## When the program changes

A download can rename tags or change a structure. `changeToken` reads counters of the controller. When two tokens
differ, read the tag list again. The client then also forgets the templates that it kept.

## Why writes are different

Read methods never change the controller. Only methods with `write` or `Modify` in their name do, and the client
never repeats them. After a timeout, you do not know if the controller applied the write. Read the tag first, then
decide.
