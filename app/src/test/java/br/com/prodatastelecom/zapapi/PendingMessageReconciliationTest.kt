package br.com.prodatastelecom.zapapi

import org.junit.Assert.assertEquals
import org.junit.Test

class PendingMessageReconciliationTest {
    @Test
    fun reconcilesTextWhenWebhookRowUsesLocalNumericIdAndAcceptedStatus() {
        val pending = ChatMessage(
            id = "pending-1", text = "Oi", direction = "outbound", time = "10:15",
            status = "pending", isPending = true, serverMessageId = "wamid.meta-1"
        )
        val webhookRow = ChatMessage(
            id = "151", text = "Oi", direction = "outbound", time = "10:15",
            status = "accepted"
        )

        assertEquals(
            setOf("pending-1"),
            PendingMessageReconciliation.matchedPendingIds(listOf(pending), listOf(webhookRow))
        )
    }

    @Test
    fun reconcilesTemplatePreviewAndMetaIdEvenWhenRowIsNotNew() {
        val template = ChatMessage(
            id = "pending-template", text = "[Template] mensagem de boas vindas",
            direction = "outbound", time = "10:15", status = "pending",
            type = "template", isPending = true, serverMessageId = "wamid.template"
        )
        val templateRow = ChatMessage(
            id = "90", text = "[Template] mensagem de boas vindas",
            direction = "outbound", time = "10:15", status = "accepted", type = "template",
            serverMessageId = "wamid.template"
        )

        assertEquals(
            setOf("pending-template"),
            PendingMessageReconciliation.matchedPendingIds(listOf(template), listOf(templateRow))
        )
    }

    @Test
    fun matchesMediaByTheLocalIdReturnedByTheUploadRoute() {
        val pending = ChatMessage(
            id = "pending-image", text = "Anexo", direction = "outbound", time = "10:15",
            status = "pending", type = "media", isPending = true, serverMessageId = "501"
        )
        val webhookRow = ChatMessage(
            id = "501", text = "[Image]", direction = "outbound", time = "10:15",
            status = "accepted", type = "image", hasMedia = true
        )

        assertEquals(
            setOf("pending-image"),
            PendingMessageReconciliation.matchedPendingIds(listOf(pending), listOf(webhookRow))
        )
    }

    @Test
    fun doesNotMatchBeforeSendReceiptOrAgainstInboundMessage() {
        val pending = ChatMessage(
            id = "pending-1", text = "Ok", direction = "outbound", time = "10:15",
            status = "pending", isPending = true
        )
        val oldRow = ChatMessage("150", "Ok", "outbound", "10:00", "delivered")
        val inbound = ChatMessage("151", "Ok", "inbound", "10:15", "received")

        assertEquals(
            emptySet<String>(),
            PendingMessageReconciliation.matchedPendingIds(listOf(pending), listOf(oldRow, inbound))
        )
    }

    @Test
    fun reconcilesCachedWebhookRowReturnedAsAStatusRefresh() {
        val pending = ChatMessage(
            id = "pending-1", text = "Ok", direction = "outbound", time = "10:15",
            status = "pending", isPending = true, serverMessageId = "wamid.current"
        )
        val cachedWebhookRow = ChatMessage("150", "Ok", "outbound", "10:15", "delivered")

        assertEquals(
            setOf("pending-1"),
            PendingMessageReconciliation.matchedPendingIds(listOf(pending), listOf(cachedWebhookRow))
        )
    }

    @Test
    fun repeatedIdenticalSendsAreReconciledOneForOne() {
        val pending = listOf(
            ChatMessage("pending-1", "Sim", "outbound", "10:15", "pending",
                isPending = true, serverMessageId = "wamid.1"),
            ChatMessage("pending-2", "Sim", "outbound", "10:16", "pending",
                isPending = true, serverMessageId = "wamid.2")
        )
        val rows = listOf(
            ChatMessage("200", "Sim", "outbound", "10:15", "accepted"),
            ChatMessage("201", "Sim", "outbound", "10:16", "accepted")
        )

        assertEquals(
            setOf("pending-1", "pending-2"),
            PendingMessageReconciliation.matchedPendingIds(pending, rows)
        )
    }
}
