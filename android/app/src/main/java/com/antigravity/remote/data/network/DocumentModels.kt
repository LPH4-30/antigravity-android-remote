package com.antigravity.remote.data.network

import kotlinx.serialization.Serializable

@Serializable
data class ReadableDocumentDto(
    val kind: String = "text", // "markdown" | "code" | "text" | "binary"
    val language: String? = null,
    val name: String = "",
    val path: String = "",
    val size: Long = 0L,
    val mimeType: String = "text/plain",
    val downloadUrl: String = "",
    val lineAnchor: String? = null,
    val content: String? = null,
    val truncated: Boolean = false
)

@Serializable
data class ReadDocumentResponseDto(
    val document: ReadableDocumentDto = ReadableDocumentDto()
)
