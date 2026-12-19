/**
 * The EtherNet/IP client: the originator side. It reads and writes the CIP objects of a device, reads and writes the
 * tags of Logix controllers, sends PCCC commands to older controllers, and runs I/O connections as a scanner.
 *
 * <h2>Start here</h2>
 * {@link com.monindo.protocol.ethip.client.EthipClient} is the entry point. Build a client, connect it, then name
 * each device with an {@link com.monindo.protocol.ethip.client.EthipTarget}. This example reads a tag of a Logix
 * controller and writes another one:
 * {@snippet id=quick-start :
 * try (EthipClient client = EthipClient.builder()
 *         .originator(vendorId, serialNumber) // your vendor id, and a serial number unique for it
 *         .anomalyReports(true)
 *         .build()) {
 *     client.connect();
 *     // @replace substring="controller" replacement='EthipTarget.logix("192.0.2.10", 0)' :
 *     LogixClient logix = client.logix(controller);
 *     TagValue counter = logix.readTag("Counter").toCompletableFuture().join();
 *     logix.writeTag(new TagName("Setpoint"), TagValue.of(CipType.DINT, 1_500)).toCompletableFuture().join();
 * }
 * }
 * The description of {@link com.monindo.protocol.ethip.client.EthipClient} lists the operations, the failures and
 * the rules for threads. The description of each package shows how to use it.
 *
 * <h2>Packages</h2>
 * <table class="striped">
 * <caption>The exported packages</caption>
 * <thead>
 * <tr><th scope="col">Package</th><th scope="col">Content</th></tr>
 * </thead>
 * <tbody>
 * <tr><th scope="row">{@link com.monindo.protocol.ethip.client}</th>
 *     <td>The client, discovery, explicit messages (unconnected and class 3 connections) and I/O connections
 *     (class 1).</td></tr>
 * <tr><th scope="row">{@link com.monindo.protocol.ethip.client.logix}</th>
 *     <td>The tag services of Logix controllers: read, write, list tags, structure templates.</td></tr>
 * <tr><th scope="row">{@link com.monindo.protocol.ethip.client.pccc}</th>
 *     <td>PCCC commands to the data files of SLC 500, MicroLogix and PLC-5 controllers.</td></tr>
 * </tbody>
 * </table>
 *
 * <p>This module requires {@code com.monindo.protocol.ethip.common} transitively. That module holds the CIP values
 * and addresses, the exceptions and the diagnostics that the client uses.
 *
 * <h2>What the client does and does not do</h2>
 * <ul>
 * <li>It changes a device only when the application calls a method that writes, resets or opens an I/O
 *     connection. The Javadoc of each such method says so.</li>
 * <li>It never sends a write again by itself, after a timeout or a lost connection.</li>
 * <li>It opens no socket before the first request.</li>
 * <li>It checks every length and count that a device sends against a bound before it uses it. The bounds are in
 *     {@link com.monindo.protocol.ethip.client.ClientLimits}.</li>
 * <li>It sends nothing to anyone but the devices that the application names. The anomaly reports go to a log
 *     line, never to the network.</li>
 * </ul>
 *
 * <p>EtherNet/IP does not authenticate devices or messages. Use the client on a network that only trusted devices
 * can reach.
 *
 * <h2>Guides</h2>
 * The <a href="https://github.com/monindo/ethip-java-client/blob/main/docs/README.md">documentation of the
 * client</a> holds tutorials and how-to guides: first steps, read and write tags, run I/O, handle errors, and more.
 */
module com.monindo.protocol.ethip.client {
    requires transitive com.monindo.protocol.ethip.common;

    exports com.monindo.protocol.ethip.client;
    exports com.monindo.protocol.ethip.client.logix;
    exports com.monindo.protocol.ethip.client.pccc;
}
