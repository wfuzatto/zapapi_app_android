package br.com.prodatastelecom.zapapi

internal enum class ConversationFilter(val label: String, val emptyMessage: String) {
    OPEN("Abertas", "Não há conversas abertas."),
    UNREAD("Não lidas", "Não há conversas não lidas."),
    CLOSED("Encerradas", "Não há conversas encerradas."),
    ARCHIVED("Arquivadas", "Não há conversas arquivadas.");

    fun matches(chat: ChatSummary): Boolean = when (this) {
        OPEN -> !chat.archived && chat.conversationStatus != "closed"
        UNREAD -> !chat.archived && chat.manualUnread
        CLOSED -> !chat.archived && chat.conversationStatus == "closed"
        ARCHIVED -> chat.archived
    }
}
