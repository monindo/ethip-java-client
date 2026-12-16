# Status codes

Reference. The codes that a device can answer, with a likely cause.

## General status (CIP)

| Code | Name | Likely cause |
|---|---|---|
| 0x00 | success | |
| 0x01 | connection failure | a Forward_Open failed; read the extended status |
| 0x02 | resource unavailable | the device has no memory or connection left |
| 0x03 | invalid parameter value | a value is out of range |
| 0x04 | path segment error | a segment of the path is wrong, or names nothing |
| 0x05 | path destination unknown | the object, instance or tag does not exist |
| 0x06 | partial transfer | more data follows; the client asks for it |
| 0x07 | connection lost | the connection of the request is gone |
| 0x08 | service not supported | the object does not offer this service |
| 0x09 | invalid attribute value | the value is not accepted |
| 0x0A | attribute list error | one attribute of a list failed |
| 0x0C | object state conflict | the object cannot do this in its state |
| 0x0E | attribute not settable | the attribute is read-only |
| 0x0F | privilege violation | the device does not allow it |
| 0x10 | device state conflict | the device cannot do this in its state |
| 0x11 | reply data too large | ask for less, or use a connection |
| 0x13 | not enough data | the request is too short |
| 0x14 | attribute not supported | the object has no such attribute |
| 0x15 | too much data | the request is too long |
| 0x16 | object does not exist | no such object |
| 0x1E | embedded service error | one request of a Multiple Service Packet failed |
| 0x1F | vendor specific error | read the documentation of the device |
| 0x25 | key failure in path | the electronic key does not match |
| 0x26 | path size invalid | the path is too short or too long |

A Logix controller can answer 0xFF with an extended status. 0x2107 says that the type of a value differs from the tag.

## Extended status of the Connection Manager (general status 0x01)

| Code | Meaning | What to change |
|---|---|---|
| 0x0100 | a connection with the same identifiers is open | wait, or use another serial number |
| 0x0103 | transport class or trigger not supported | the device does not offer this connection type |
| 0x0106 | another exclusive owner holds the outputs | use input-only, or stop the other owner |
| 0x0108 | connection type not accepted | try unicast instead of multicast, or the reverse |
| 0x0111 | interval or timeout multiplier out of range | use a slower interval |
| 0x0113 | the device has no connection left | close unused connections |
| 0x0114 | the key names another vendor or product | the vendor id and product code of the key |
| 0x0115 | the key names another device type | the device type of the key |
| 0x0116 | the key names another revision | the revision of the key, or `compatible` |
| 0x0117 | the path names no connection of the device | check the connection points |
| 0x0127 | wrong output size | check the size and the run/idle header |
| 0x0128 | wrong input size | check the size and the run/idle header |
| 0x0129 | wrong size of the configuration data | check the EDS file |
| 0x0315 | the device cannot read the key | send no key |

Devices differ. A device can use a code that this table does not have: the client keeps it as it is.

## PCCC status

The client raises `PcccException`. The CIP status is 0, but the controller refused the command. A status of 0xF0
has an extended status.

| Extended status | Meaning |
|---|---|
| 0x01 | a field has an illegal value |
| 0x02 | the address has too few levels |
| 0x03 | the address has too many levels |
| 0x06 | the address points to nothing usable, for example a file that does not exist |
| 0x07 | the file has the wrong size, for example a read past its end |
| 0x09 | the data or the file is too large |
| 0x0B | access denied |
| 0x0E | the controller cannot run this command |
| 0x10 | no access |
| 0x11 | illegal data type |
| 0x17 | the types do not match |
| 0x1A | another node has the file open |
| 0x1B | another node owns the program |

A controller can use a code that this table does not have: the client keeps it as it is.

## Encapsulation status

The client raises `EncapsulationException`.

| Code | Meaning |
|---|---|
| 0x0001 | command not supported |
| 0x0002 | the device has no memory left |
| 0x0003 | the data is not correct |
| 0x0064 | invalid session handle |
| 0x0069 | protocol version not supported |
