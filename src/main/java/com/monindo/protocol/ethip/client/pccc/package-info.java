/**
 * PCCC commands over CIP (Execute PCCC): data files of SLC 500 and MicroLogix controllers, and word range and typed
 * commands of PLC-5 controllers. Read methods never change the controller. Only the write methods change it.
 *
 * <p>{@link PcccClient} sends the commands. Get it from
 * {@link com.monindo.protocol.ethip.client.EthipClient#pccc(com.monindo.protocol.ethip.client.EthipTarget)
 * EthipClient.pccc}: it needs the originator identity of the client. {@link DataAddress} names an element or a bit of a
 * data file, in the usual text form such as {@code N7:0} or {@code B3:0/5}.
 * {@snippet class=JavadocSnippetsTest region=pccc}
 *
 * <p>When the controller refuses a command, the stage fails with {@link PcccException}, which gives the PCCC status.
 *
 * <p>This package is checked against one third-party simulator only, not against physical controllers. The order of the
 * characters in a string is not confirmed.
 */
package com.monindo.protocol.ethip.client.pccc;
