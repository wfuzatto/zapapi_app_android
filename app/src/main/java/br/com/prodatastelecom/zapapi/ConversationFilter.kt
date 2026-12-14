package br.com.prodatastelecom.zapapi

/** Filtros equivalentes aos da caixa de entrada web e da API móvel V2. */
enum class ConversationFilter(val label: String, val apiStatus: String) {
    OPEN("Abertas", "open"),
    UNREAD("Não lidas", "unread"),
    CLOSED("Encerradas", "closed"),
    ARCHIVED("Arquivadas", "archived")
}
