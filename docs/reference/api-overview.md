# API overview

Reference. The exported types. The Javadoc of each type gives the details.

## Package `com.monindo.protocol.ethip.client`

| Type | Role | Main members |
|---|---|---|
| `EthipClient` | the originator; thread-safe | `builder`, `connect`, `close`, `identify`, `discover`, `getAttribute`, `getAllAttributes`, `getAttributeList`, `setAttribute`, `send`, `channel`, `openConnection`, `openIo`, `logix`, `pccc`, `statistics` |
| `EthipTarget` | a device and the route to it | `of`, `logix`, `address`, `route` |
| `MessageChannel` | a path for explicit messages | `send`, `sendAll`, `maxRequestOctets` |
| `CipConnection` | a class 3 connection | `send`, `sendAll`, `size`, `close`, `closeAsync` |
| `ConnectionOptions` | parameters of a class 3 connection | `defaults`, `withSize`, `withKey` |
| `ServiceRequest`, `ServiceReply` | one CIP request and reply | `service`, `path`, `data`, `status`, `requireSuccess` |
| `AttributeSpec`, `AttributeResult` | for `getAttributeList` | attribute, size, status, value |
| `DiscoveredDevice` | one answer of a discovery | `source`, `identity` |
| `IoOptions` | parameters of a class 1 connection | `exclusiveOwner`, `inputOnly`, `listenOnly` |
| `IoConnection` | an open class 1 connection | `output`, `run`, `input`, `outputInterval`, `inputInterval`, `multicast`, `close` |
| `IoListener` | receives input and the end | `inputChanged`, `ended` |
| `ClientLimits` | bounds | see [configuration](configuration.md#limits) |

## Package `com.monindo.protocol.ethip.client.logix`

| Type | Role | Main members |
|---|---|---|
| `LogixClient` | tag services over a channel | `readTag`, `readTags`, `writeTag`, `writeStructures`, `readModifyWrite`, `listTags`, `listPrograms`, `listProgramTags`, `readStructure`, `readStructures`, `writeStructure`, `decodeStructures`, `subscribe`, `StructureTags`, `readTemplate`, `changeToken` |
| `LogixStructure` | one structure with members by name | `get`, `bool`, `integer`, `real`, `text`, `structure`, `with`, `toMap` |
| `TagSubscription`, `TagListener` | tags read again and again, changes reported | `close`, `isActive`; `changed`, `failed`, `recovered` |
| `SymbolInstance` | a tag address by symbol instance | `of`, `element`, `member`, `segments` |
| `TagInfo` | one tag of the list | `name`, `instanceId`, `symbolType`, `isStructure`, `dimensions`, `templateId`, `type` |
| `ProgramTag` | one tag of a program (not official, existing practice) | `program`, `name`, `symbolType`, `tagName`, `isStructure`, `dimensions`, `templateId`, `type` |
| `TagResult` | one tag of a grouped read | `name`, `status`, `value` |
| `Template`, `TemplateMember` | a structure definition | `name`, `handle`, `structureSize`, `members` |

## Package `com.monindo.protocol.ethip.client.pccc`

| Type | Role | Main members |
|---|---|---|
| `PcccClient` | PCCC commands over a channel | `read`, `write`, `readStrings`, `writeStrings`, `readPlc5Words`, `writePlc5Words`, `readPlc5Typed`, `writePlc5Typed`, `readPlc5TypedStrings`, `writePlc5TypedStrings` |
| `DataAddress` | an element or a bit of a data file | `parse`, `type`, `file`, `element`, `bit` |
| `FileType` | the kind of a data file | `prefix`, `dataType` |
| `PcccException` | a command that the controller refused | `status`, `extendedStatus` |

## From ethip-common

Values (`CipValue`, `TagValue`, `CipType`, `CipData`), addresses (`CipPath`, `TagName`, `Route`, `ClassId`,
`InstanceId`, `AttributeId`, `ServiceCode`), `DeviceIdentity`, `CipStatus`, the exceptions and the diagnostic types.
