# How to report a protocol anomaly

How-to guide. A protocol anomaly is a message from a device that the client cannot decode, or a reply that belongs to
no request. Either the device or the client is at fault. Use this guide to log these anomalies and to send one to the
maintainers, so that they can find the cause and correct the client when it is at fault.

## Turn on the reports

Set `anomalyReports(true)` on the builder:

```java
EthipClient client = EthipClient.builder()
        .anomalyReports(true)
        .originator(vendorId, serialNumber)
        .build();
```

The client then writes one line for each anomaly to the `System.Logger` named `com.monindo.protocol.ethip.anomaly`,
at level `WARNING`. The client sends nothing to the network or to the maintainers.

## Route the lines to your log

By default, `System.Logger` writes to `java.util.logging`. If your application uses another logging framework,
install its `System.Logger` bridge. Do not filter out level `WARNING` of the logger
`com.monindo.protocol.ethip.anomaly`.

## Find the line of an anomaly

Each line starts with `EtherNet/IP anomaly report <id>`. One line holds the whole report.

The id also appears in two other places:

- The diagnostic event of the anomaly: its detail ends with `(report <id>)`.
- The failure of a Logix, PCCC, attribute list or connection request whose reply does not decode: the message of the
  `MalformedMessageException` ends with `(report <id>)`.

Search the log for the id to find the line.

## Read the line before you send it

The line holds one message, the versions of the library and of Java, and the name of the operating system. When the
application called `identify` or `discover` for the device before, the line also holds the vendor id, the device type,
the product code, the revision and the product name of the device.

The client removes from the message:

- the IP addresses: it writes `192.0.2.<n>` in their place,
- the tag names and the other symbols: it writes `x` in place of each character,
- the process data of I/O connections, the attribute values, the structure values and the data of PCCC commands: it
  writes zeros in their place.

Numbers stay in the message, such as class, instance and attribute ids, values of elementary tags, connection
parameters and serial numbers. If one of them must stay private, do not send the line. Do not change the line: the
maintainers check it against its hash.

The [report format](https://github.com/monindo/ethip-java-common/blob/main/docs/reference/anomaly-reports.md) lists
every field.

## Open the issue

1. Search the issues of the client for the signature in the issue title, for example
   `cip/SECURITY_MALFORMED/get-attribute-single/3f2a`. If an issue has it, add your line there as a comment.
2. Otherwise, open the link in the line. It opens the issue form with its title filled in.
3. Paste the whole line into the field "Anomaly report".
4. Give the vendor, the model and the firmware revision of the device.
5. Tell what the application asked from the device, and how often the anomaly occurs.
6. Submit the issue.

## Report a possible security issue

Some lines say `possible security issue in the library` and have no issue link. Do not open a public issue for
these lines. Send the line by e-mail, as the [security policy](../../SECURITY.md) tells.

## How often a line appears

- The client writes one line for an anomaly of one vendor.
- It writes the same anomaly again at most once an hour, with the number of occurrences.
- It writes at most 10 lines in a minute.
- It writes no line for a message longer than 8192 octets.

## What the client does not report

- A message from an I/O connection that the client did not open.
- A Logix or PCCC client that the application builds itself, with `new LogixClient(..)` or `new PcccClient(..)`.
  Use `EthipClient.logix(..)` and `EthipClient.pccc(..)` to get the reports.
