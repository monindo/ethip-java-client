/**
 * The EtherNet/IP client: explicit messages, class 3 connections, I/O connections and discovery.
 *
 * <h2>The client and its targets</h2>
 * {@link EthipClient} is the entry point. One client talks to many devices. An {@link EthipTarget} names one
 * device: its address, and a route when the request goes further, for example to a controller in a chassis slot.
 * {@snippet class=JavadocSnippetsTest region=quick-start}
 *
 * <h2>Three ways to talk to a device</h2>
 * <table class="striped">
 * <caption>Message types and the API that sends them</caption>
 * <thead>
 * <tr><th scope="col">Way</th><th scope="col">Use it for</th><th scope="col">API</th></tr>
 * </thead>
 * <tbody>
 * <tr><th scope="row">Unconnected messages</th>
 *     <td>Occasional requests. No setup is needed.</td>
 *     <td>{@link EthipClient#getAttribute EthipClient.getAttribute}, {@link EthipClient#send EthipClient.send},
 *     {@link EthipClient#channel EthipClient.channel}</td></tr>
 * <tr><th scope="row">Class 3 connection</th>
 *     <td>Many requests to one device. The device keeps resources for the connection, and requests can be
 *     larger.</td>
 *     <td>{@link EthipClient#openConnection EthipClient.openConnection}, {@link CipConnection}</td></tr>
 * <tr><th scope="row">I/O connection (class 1)</th>
 *     <td>Cyclic exchange of process data with the assemblies of a device, over UDP.</td>
 *     <td>{@link EthipClient#openIo EthipClient.openIo}, {@link IoOptions}, {@link IoConnection},
 *     {@link IoListener}</td></tr>
 * </tbody>
 * </table>
 *
 * <p>A {@link MessageChannel} is a way to send explicit messages to one device: the channel of unconnected
 * messages ({@link EthipClient#channel EthipClient.channel}) or a {@link CipConnection}. The tag clients of
 * {@link com.monindo.protocol.ethip.client.logix} and {@link com.monindo.protocol.ethip.client.pccc} work over any
 * channel.
 *
 * <h2>Results and errors</h2>
 * Every method that talks to a device returns a {@link java.util.concurrent.CompletionStage} at once and does not
 * block. The stage completes with the result, or fails with an {@link com.monindo.protocol.ethip.EthipException},
 * for example a {@link com.monindo.protocol.ethip.CipException} when the device refuses the request. The package
 * {@link com.monindo.protocol.ethip} lists these exceptions and what to do about each one. A wrong call, such as a
 * request before {@link EthipClient#connect()}, throws at once.
 *
 * <h2>Threads</h2>
 * The client is safe for use by many threads. The stages complete on the callback executor, one thread by default.
 * Do not block that thread: a {@code join()} inside a callback waits for a stage that the same thread must
 * complete, so it never returns. Move long work to your own executor.
 * {@snippet class=JavadocSnippetsTest region=async}
 *
 * <h2>Writes</h2>
 * The client changes a device only when the application calls a method that writes, resets or opens an I/O
 * connection. It sends a read again after a timeout or a lost connection when
 * {@link EthipClient.Builder#retries Builder.retries} asks for it. It never sends a write again: after a write fails
 * with a timeout, read the value, then decide.
 *
 * <h2>Bounds</h2>
 * {@link ClientLimits} bounds the queues, the timeout and every value that a device can make the client keep. A
 * device that sends more than a bound gets its reply refused, not a larger buffer.
 */
package com.monindo.protocol.ethip.client;
