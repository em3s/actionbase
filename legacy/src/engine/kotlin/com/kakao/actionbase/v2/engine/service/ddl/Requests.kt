package com.kakao.actionbase.v2.engine.service.ddl

import com.fasterxml.jackson.databind.JsonNode
import com.kakao.actionbase.v2.core.code.Index
import com.kakao.actionbase.v2.core.code.Cache
import com.kakao.actionbase.v2.core.metadata.DirectionType
import com.kakao.actionbase.v2.core.metadata.Group
import com.kakao.actionbase.v2.core.metadata.LabelType
import com.kakao.actionbase.v2.core.metadata.MutationMode
import com.kakao.actionbase.v2.core.types.EdgeSchema
import com.kakao.actionbase.v2.engine.audit.Audit
import com.kakao.actionbase.v2.engine.metadata.StorageType

interface DdlRequest {
    val audit: Audit
}

data class DdlPage<ResultDTO>(
    val count: Long = 0,
    val content: List<ResultDTO>,
)

data class ServiceCreateRequest(
    val desc: String,
    override val audit: Audit = Audit.default,
) : DdlRequest

data class ServiceUpdateRequest(
    val active: Boolean?,
    val desc: String?,
    override val audit: Audit = Audit.default,
) : DdlRequest

data class ServiceDeleteRequest(
    override val audit: Audit = Audit.default,
) : DdlRequest

data class StorageCreateRequest(
    val desc: String,
    val type: StorageType,
    val conf: JsonNode,
    override val audit: Audit = Audit.default,
) : DdlRequest

data class StorageUpdateRequest(
    val active: Boolean?,
    val desc: String?,
    val type: StorageType?,
    val conf: JsonNode?,
    override val audit: Audit = Audit.default,
) : DdlRequest

data class AliasCreateRequest(
    val desc: String,
    val target: String,
    override val audit: Audit = Audit.default,
) : DdlRequest

data class AliasUpdateRequest(
    val active: Boolean?,
    val desc: String?,
    val target: String?,
    override val audit: Audit = Audit.default,
) : DdlRequest

data class AliasDeleteRequest(
    override val audit: Audit = Audit.default,
) : DdlRequest

data class LabelCreateRequest(
    val desc: String,
    val type: LabelType,
    val schema: EdgeSchema,
    val dirType: DirectionType,
    val storage: String,
    val groups: List<Group> = emptyList(),
    val indices: List<Index> = emptyList(),
    val caches: List<Cache> = emptyList(),
    val event: Boolean = false,
    val readOnly: Boolean = false,
    val mode: MutationMode = MutationMode.SYNC,
    override val audit: Audit = Audit.default,
) : DdlRequest

data class LabelUpdateRequest(
    val active: Boolean?,
    val desc: String?,
    val type: LabelType?,
    val schema: EdgeSchema?,
    val groups: List<Group>?,
    val indices: List<Index>?,
    val readOnly: Boolean?,
    val mode: MutationMode?,
    val caches: List<Cache>?,
    override val audit: Audit = Audit.default,
) : DdlRequest

data class LabelDeleteRequest(
    override val audit: Audit = Audit.default,
) : DdlRequest
