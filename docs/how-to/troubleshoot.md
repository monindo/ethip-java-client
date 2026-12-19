# Troubleshoot the client

How-to guide. Find the cause of a problem. Turn on the diagnostics first: see
[Handle errors](handle-errors.md#watch-what-happens). The messages often name the setting to change.

## Requests

| Symptom | Likely cause | What to do |
|---|---|---|
| `ConnectionClosedException: connect failed` | wrong address, or nothing listens on TCP 44818 | check the address and the firewall |
| `EthipTimeoutException` for every request | a firewall drops the replies, or the route is wrong | check the slot; try `identify` |
| `CipException` 0x04 or 0x05 | the path names nothing: a tag or object that does not exist | check the name and the scope (`Program:`) |
| `CipException` 0x08 | the device does not offer this service | check the object documentation |
| `CipException` 0x0F | the device does not allow it | check the key switch and the access rules |
| `CipException` 0xFF with 0x2107 | the type of the value differs from the tag | use the type of the tag |
| `MalformedMessageException`: reply without the reply bit | the device does not follow the protocol | read [Replies without the reply bit](../reference/configuration.md#replies-without-the-reply-bit) |
| `OverloadException` | the queue of the target is full | slow down, or raise `queuedRequestsPerConnection` |
| `IllegalStateException: call connect() first` | the client is not started | call `connect` |

## I/O connections

| Symptom | Likely cause | What to do |
|---|---|---|
| `openIo` fails with 0x01 and 0x0106 | another controller owns the outputs | use input-only or listen-only, or stop the other one |
| 0x01 with 0x0127 or 0x0128 | a size differs from the one of the device | read the EDS file; check the run/idle header |
| 0x01 with 0x0111 | the interval is out of the range of the device | use a slower interval |
| 0x01 with 0x0114, 0x0115 or 0x0116 | the electronic key does not match | see [electronic keys](../reference/configuration.md#electronic-keys) |
| "cannot open UDP port 2222" | another program uses the port | stop it; only one program per computer can use it |
| no `inputChanged` call | a firewall blocks UDP 2222; the multicast group is not forwarded | allow the port; try unicast |
| the connection ends with "timed out" | datagrams are lost or late | raise the interval or the timeout multiplier |

## A device that does not follow the protocol

Turn on `anomalyReports(true)`. Each `SECURITY_MALFORMED` event then names a report line that you can send to the
maintainers. See [report a protocol anomaly](report-a-protocol-anomaly.md).

## Ask for help

Give the version, the diagnostic events and the exception message. Do not attach captures of a production network.
