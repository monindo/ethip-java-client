# Documentation of ethip-java-client

Start with [First steps: talk to a device](tutorials/first-steps.md). Then use the how-to guides for a task, the
reference for exact names and defaults, and the explanation to understand the design.

New to EtherNet/IP: after the tutorial, read [EtherNet/IP and CIP](explanation/ethernet-ip-and-cip.md). To build the
library or report a bug, read [CONTRIBUTING.md](../CONTRIBUTING.md).

## Tutorials

| Page | Content |
|---|---|
| [First steps: talk to a device](tutorials/first-steps.md) | Connect, identify, read an attribute, read and write a tag |
| [First I/O connection](tutorials/first-io-connection.md) | Exchange cyclic data and see a timeout |

## How-to guides

| Page | Content |
|---|---|
| [Discover devices](how-to/discover-devices.md) | Find devices on a network |
| [Read and write Logix tags](how-to/read-and-write-tags.md) | Connect, read, write and list tags |
| [Read structures](how-to/read-structures.md) | Structures by member name, templates and bits |
| [Watch tags](how-to/watch-tags.md) | Get tag values when they change |
| [Read and write SLC, MicroLogix and PLC-5 data](how-to/read-pccc.md) | SLC 500, MicroLogix and PLC-5 data |
| [Read and write attributes](how-to/read-and-write-attributes.md) | The CIP object services |
| [Use a class 3 connection](how-to/use-a-class3-connection.md) | Connected explicit messages |
| [Run an I/O connection](how-to/run-io.md) | Exchange cyclic I/O data with a device |
| [Handle errors](how-to/handle-errors.md) | Exceptions, retries and diagnostics |
| [Use the asynchronous API](how-to/use-the-async-api.md) | Stages, timeouts and threads |
| [Troubleshoot the client](how-to/troubleshoot.md) | Symptom, cause and fix |
| [Report a protocol anomaly](how-to/report-a-protocol-anomaly.md) | Log a message that breaks the protocol and report it |

## Reference

| Page | Content |
|---|---|
| [Compatibility](reference/compatibility.md) | Tested third-party servers |
| [API overview](reference/api-overview.md) | The exported types |
| [Configuration of ethip-client](reference/configuration.md) | Builder settings, limits and defaults |
| [Services of ethip-client](reference/supported-services.md) | What the client sends |
| [Status codes](reference/status-codes.md) | Status codes and their causes |
| [Glossary](reference/glossary.md) | Terms |

## Explanation

| Page | Content |
|---|---|
| [EtherNet/IP and CIP, from the originator side](explanation/ethernet-ip-and-cip.md) | The protocol, from the envelope to the bytes |
| [Logix tags](explanation/logix-tags.md) | Tags, types, structures and fragments |
| [I/O connections of ethip-client](explanation/io.md) | I/O connections, run/idle and timeouts |
| [Security of ethip-client](explanation/security.md) | What the client protects and what it cannot |
| [Architecture of the client](explanation/architecture.md) | Code tour for contributors |

## Security

EtherNet/IP has no authentication and no encryption. Put your devices in a protected network zone. Do not expose
ports 44818 or 2222 to an office network or to the Internet.

## Maintenance

Each page describes the current code. Update a page when the public API, a default or a behaviour that it describes
changes. `DocsConsistencyTest` checks that every page is in this index and that its links resolve.
