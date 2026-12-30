# Changelog

The changes in each released version of this library, the most recent first. Each version also has a release page on
GitHub, with how to get the files and how to verify them.

## 0.2.2 - 2026-12-30

- The code of the library did not change since 0.2.1. This release keeps the same version as the other ethip libraries.
- Documentation: the README no longer says what was not tested. The compatibility page holds the test facts.

## 0.2.1 - 2026-12-28

- Fix: a BOOL whose type code gives its bit number, such as `0x03C1` for bit 3, now reads correctly. Before, the read of
  a BOOL at bit 1 to 7 of its octet failed.
- Security: with `retries`, the client sends the service codes `0x4C`, `0x52` and `0x55` again only on a tag and on the
  Symbol and Template objects. Another object can use these codes to change the device. Before, the client could send
  such a request more than one time.
- Security: the client closes a connection as soon as the device announces a message above the limit. Before, it first
  made a buffer of that size.
- Fix: when the device accepts a class 3 connection that the client cannot use, the client asks the device to close it.
  Before, the device kept it until its timeout.
- Changed behaviour: a session reply with status 0 and no session handle fails with `MalformedMessageException`. Before,
  the failure was an `EncapsulationException` with status 0.
- Changed behaviour: `CipPath.Logical` refuses a class or an attribute above `0xFFFF` with `IllegalArgumentException`.
- Documentation: the compatibility page counted one test with cipdip as passed, but it meets a deviation of that server.
  The page now gives 167 of 185 tests, not 168.
- The "Protocol anomaly" issue form no longer asks for the report of `ethip probe`. That report now holds the
  addresses, names and values of a device.
- No type or method was added or removed.

## 0.2.0 - 2026-12-25

- Security: `LogixStructure.toMap()` refuses a structure whose members overlap too much. Before, a hostile device could
  make it use memory and time without a limit.
- Security: the client drops a connection that is not ready after three request timeouts. Before, a silent device could
  hold it open while new requests came.
- Changed behaviour: a finite number that is too large for a REAL, such as `1e39`, is refused with
  `IllegalArgumentException`. Before, the device received infinity.
- Changed behaviour: `LogixStructure.with` and `as` refuse a finite number that does not fit the member or the record
  component.
- Fix: `readTags` splits a packet when the device says that its answer is too large. Before, the whole read failed.
- Fix: `readTags` reads a tag alone when its value has no room in the packet. If the device refuses it again, only that
  tag fails.
- Fix: the calls of an `IoListener` for one connection come one at a time and in order. `ended` is the last call.
- Fix: an exception in an `IoListener` does not stop the connection. The client reports it as a `HANDLER_ERROR` event.
- Fix: when the device accepts an I/O connection that the client cannot use, the client asks the device to close it.
- Fix: `close()` no longer waits for a callback that calls `statistics()`.
- Fix: the structure methods read the tag list again, once, when a tag became a structure after a program change.
- No type or method was added or removed.

## 0.1.3 - 2026-12-22

- New: structures by member name. `LogixClient` has `readStructure`, `readStructures`, `writeStructure` and
  `decodeStructures`. The new type `LogixStructure` also gives the bits of a BOOL array and maps to records.
- New: tag subscriptions. `LogixClient.subscribe` reads tags at a period and reports the changes, with an optional
  deadband, to a `TagListener`. A `TagSubscription` stops the reads.
- New guide "Watch tags". The guide "Read structures" now uses member names.
- Security: the client checks the templates of a structure against limits. It refuses a template that holds itself.
- Fix: `EthipClient.close()` now fails a discovery that still collects replies, with `ConnectionClosedException`.
- Fix: a discovery that cannot send its request now closes its socket.
- Fix: the input listener of an I/O connection now gets each input with the run bit that came with it.
- The library moved from Maven Central to the Maven repository `https://maven.monindo.com`. The Maven coordinates are
  the same. Maven Central does not get this version.
- The README links to the Javadoc and the SBOM on `https://maven.monindo.com`. It tells how to verify a signature.
- The "Protocol anomaly" issue form has a new optional field for the report of `ethip probe`.

## 0.1.2 - 2026-12-19

- New builder option `EthipClient.Builder.anomalyReports(boolean)`, default false. With it, each message that the
  client cannot decode, and each reply to no request, gives an anomaly report. The client refuses the same messages as
  before.
- A report is one `WARNING` line on the `System.Logger` named `com.monindo.protocol.ethip.anomaly`, with a link to the
  new "Protocol anomaly" issue form. The diagnostic event and the `MalformedMessageException` give the id of the
  report. The new guide "Report a protocol anomaly" tells how to send it.
- Security: a report removes IP addresses, tag names, attribute values, structure values, PCCC data and I/O data.
  Numbers stay. A report about an exception inside the client asks for private disclosure. The client writes at most
  10 reports in one minute.
- The API documentation is complete: the defaults, ranges, failures and threads of each public type. Its examples run
  as tests, and it links to the API documentation of ethip-common.
- `CHANGELOG.md` lists the changes of each version. The README links to it.
- Security: the build for Maven Central no longer runs on GitHub. GitHub keeps no build provenance attestation for the
  jars of this version.

## 0.1.1 - 2026-12-16

- No change to the code or the tests.
- Maven Central has the library as `com.monindo.protocol:ethip-client:0.1.1`. Its pom now gives the project page and a
  developer contact.
- A GitHub workflow builds and tests the release tag for Maven Central. GitHub keeps a build provenance attestation for
  each jar.
- The README has a new "Add the dependency" section, for Maven and Gradle. The first-steps tutorial takes the library
  from Maven Central, not from a local build.
- Security: every file on Maven Central has a signature from the release key `9B8950E0AE271249B236D7537F608781D4225E28`.

## 0.1.0 - 2026-12-16

- First public release.
- Logix tags by name or by symbol instance: read, write and list, with structures and large arrays. Program tags have
  their own list.
- SLC 500, MicroLogix and PLC-5 data files over PCCC.
- Device discovery, attribute services and explicit messages, unconnected or on a class 3 connection.
- Class 1 I/O connections, unicast and multicast, with electronic keys.
- An asynchronous API based on `CompletionStage`.
- Security: every queue, table and decoder has a limit. Retries are off by default, and only requests that read are
  retried. A reply without the reply bit is refused, unless you set `acceptRepliesWithoutReplyBit`.
