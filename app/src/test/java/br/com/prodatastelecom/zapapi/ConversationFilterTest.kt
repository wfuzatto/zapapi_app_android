package br.com.prodatastelecom.zapapi

import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationFilterTest {
    private fun chat(status: String = "open", archived: Boolean = false, unread: Boolean = false) =
        ChatSummary(
            id = "1-5511999999999", name = "Contato", phone = "5511999999999",
            preview = "Oi", time = "10:00", unread = if (unread) 1 else 0,
            conversationStatus = status, archived = archived, manualUnread = unread
        )

    @Test
    fun openShowsOnlyNonArchivedOpenConversations() {
        assertEquals(true, ConversationFilter.OPEN.matches(chat()))
        assertEquals(false, ConversationFilter.OPEN.matches(chat(status = "closed")))
        assertEquals(false, ConversationFilter.OPEN.matches(chat(archived = true)))
    }

    @Test
    fun unreadShowsManualUnreadNonArchivedConversations() {
        assertEquals(true, ConversationFilter.UNREAD.matches(chat(unread = true)))
        assertEquals(false, ConversationFilter.UNREAD.matches(chat()))
        assertEquals(false, ConversationFilter.UNREAD.matches(chat(archived = true, unread = true)))
    }

    @Test
    fun closedShowsOnlyNonArchivedClosedConversations() {
        assertEquals(true, ConversationFilter.CLOSED.matches(chat(status = "closed")))
        assertEquals(false, ConversationFilter.CLOSED.matches(chat()))
        assertEquals(false, ConversationFilter.CLOSED.matches(chat(status = "closed", archived = true)))
    }

    @Test
    fun archivedShowsArchivedRegardlessOfStatus() {
        assertEquals(true, ConversationFilter.ARCHIVED.matches(chat(status = "open", archived = true)))
        assertEquals(true, ConversationFilter.ARCHIVED.matches(chat(status = "closed", archived = true)))
        assertEquals(false, ConversationFilter.ARCHIVED.matches(chat()))
    }
}
