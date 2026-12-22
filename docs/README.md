# Documentation of ethip-client

This library is the client (originator) of a Java library for EtherNet/IP and CIP.

## Where to start

- **New to EtherNet/IP:** do [First steps](tutorials/first-steps.md). Then read
  [EtherNet/IP and CIP](explanation/ethernet-ip-and-cip.md).
- **You know EtherNet/IP:** read the [README](../README.md), then go to a how-to guide.
- **You want to know how the library works inside:** read [Architecture](explanation/architecture.md). To build it
  or report a bug, read [CONTRIBUTING.md](../CONTRIBUTING.md).

## Learn

| Page | Type | Content |
|---|---|---|
| [tutorials/first-steps.md](tutorials/first-steps.md) | Tutorial | Connect, identify, read an attribute, read and write a tag |
| [tutorials/first-io-connection.md](tutorials/first-io-connection.md) | Tutorial | Exchange cyclic data and see a timeout |

## Do a task

| Page | Type | Content |
|---|---|---|
| [how-to/discover-devices.md](how-to/discover-devices.md) | How-to guide | Find devices on a network |
| [how-to/read-and-write-tags.md](how-to/read-and-write-tags.md) | How-to guide | Connect, read, write and list tags |
| [how-to/read-structures.md](how-to/read-structures.md) | How-to guide | Structures by member name, templates and bits |
| [how-to/watch-tags.md](how-to/watch-tags.md) | How-to guide | Get tag values when they change |
| [how-to/read-pccc.md](how-to/read-pccc.md) | How-to guide | SLC 500, MicroLogix and PLC-5 data |
| [how-to/read-and-write-attributes.md](how-to/read-and-write-attributes.md) | How-to guide | The CIP object services |
| [how-to/use-a-class3-connection.md](how-to/use-a-class3-connection.md) | How-to guide | Connected explicit messages |
| [how-to/run-io.md](how-to/run-io.md) | How-to guide | Exchange cyclic I/O data with a device |
| [how-to/handle-errors.md](how-to/handle-errors.md) | How-to guide | Exceptions, retries and diagnostics |
| [how-to/use-the-async-api.md](how-to/use-the-async-api.md) | How-to guide | Stages, timeouts and threads |
| [how-to/troubleshoot.md](how-to/troubleshoot.md) | How-to guide | Symptom, cause and fix |
| [how-to/report-a-protocol-anomaly.md](how-to/report-a-protocol-anomaly.md) | How-to guide | Log a message that breaks the protocol and report it |

## Look up

| Page | Type | Content |
|---|---|---|
| [reference/compatibility.md](reference/compatibility.md) | Reference | Tested third-party servers |
| [reference/api-overview.md](reference/api-overview.md) | Reference | The exported types |
| [reference/configuration.md](reference/configuration.md) | Reference | Builder settings, limits and defaults |
| [reference/supported-services.md](reference/supported-services.md) | Reference | What the client sends |
| [reference/status-codes.md](reference/status-codes.md) | Reference | Status codes and their causes |
| [reference/glossary.md](reference/glossary.md) | Reference | Terms |

## Understand

| Page | Type | Content |
|---|---|---|
| [explanation/ethernet-ip-and-cip.md](explanation/ethernet-ip-and-cip.md) | Explanation | The protocol, from the envelope to the bytes |
| [explanation/logix-tags.md](explanation/logix-tags.md) | Explanation | Tags, types, structures and fragments |
| [explanation/io.md](explanation/io.md) | Explanation | I/O connections, run/idle and timeouts |
| [explanation/security.md](explanation/security.md) | Explanation | What the client protects and what it cannot |
| [explanation/architecture.md](explanation/architecture.md) | Explanation | Code tour for contributors |

## Security

EtherNet/IP has no authentication and no encryption. Put your devices in a protected network zone. Do not expose
ports 44818 or 2222 to an office network or to the Internet.
