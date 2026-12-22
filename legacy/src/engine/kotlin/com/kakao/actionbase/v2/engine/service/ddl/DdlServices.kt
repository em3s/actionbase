package com.kakao.actionbase.v2.engine.service.ddl

import com.kakao.actionbase.engine.Alias
import com.kakao.actionbase.engine.Collection
import com.kakao.actionbase.engine.Conflict
import com.kakao.actionbase.engine.Database
import com.kakao.actionbase.engine.Definition
import com.kakao.actionbase.engine.NotFound
import com.kakao.actionbase.engine.control.Definitions
import com.kakao.actionbase.engine.json
import com.kakao.actionbase.v2.engine.Graph
import com.kakao.actionbase.v2.engine.edge.MutationResult
import com.kakao.actionbase.v2.engine.entity.AliasEntity
import com.kakao.actionbase.v2.engine.entity.EntityName
import com.kakao.actionbase.v2.engine.entity.LabelEntity
import com.kakao.actionbase.v2.engine.entity.ServiceEntity
import com.kakao.actionbase.v2.engine.entity.StorageEntity
import legacy.toV3
import legacy.toV4
import reactor.core.publisher.Mono
import tools.jackson.databind.node.ObjectNode

/** Old definition calls on v4 Definitions. A v4 refusal becomes the v3 status or exception for the same situation. */
abstract class DdlService<Entity : Any, Create : DdlRequest, Update : DdlRequest, Delete : DdlRequest, D : Definition>(
    private val definitions: Definitions,
    private val type: Class<D>,
) {
    protected abstract fun definition(
        name: EntityName,
        request: Create,
    ): D

    protected abstract fun patch(
        name: EntityName,
        request: Update,
    ): Mono<Map<String, Any?>>

    protected abstract fun entity(definition: D): Entity

    protected open fun path(name: EntityName): Pair<String, String?> = name.service to name.nameNotNull

    protected open fun parent(name: EntityName): String? = name.service

    fun create(
        name: EntityName,
        request: Create,
    ): Mono<DdlStatus<Entity>> =
        Mono
            .defer { definitions.create(definition(name, request), request.audit.actor) }
            .map { DdlStatus(DdlStatus.Status.CREATED, entity(it)) }
            .onErrorResume(Conflict::class.java) { taken ->
                getSingle(name)
                    .map { DdlStatus<Entity>(DdlStatus.Status.ERROR, message = taken.message) }
                    .switchIfEmpty(Mono.error { IllegalArgumentException(taken.message, taken) })
            }
            .onErrorMap(NotFound::class.java) { IllegalArgumentException(it.message, it) }

    fun update(
        name: EntityName,
        request: Update,
    ): Mono<DdlStatus<Entity>> =
        patch(name, request)
            .flatMap { patch ->
                val (database, item) = path(name)
                definitions.update(type, json.valueToTree<ObjectNode>(patch.filterValues { it != null }), request.audit.actor, database, item)
            }.map { DdlStatus(DdlStatus.Status.UPDATED, entity(it)) }
            .onErrorResume(NotFound::class.java) { Mono.just(DdlStatus(DdlStatus.Status.IDLE)) }

    fun delete(
        name: EntityName,
        request: Delete,
    ): Mono<DdlStatus<Entity>> {
        val (database, item) = path(name)
        return definitions
            .delete(type, database, item)
            .then(Mono.just(DdlStatus<Entity>(DdlStatus.Status.DELETED)))
            .onErrorResume(NotFound::class.java) { Mono.just(DdlStatus(DdlStatus.Status.IDLE)) }
            .onErrorMap(Conflict::class.java) { IllegalArgumentException(it.message, it) }
    }

    fun createMetadataOnlyForTest(
        name: EntityName,
        request: Create,
    ): Mono<MutationResult> = Mono.error(UnsupportedOperationException("compat: v4 never stores $name without refreshing the catalog, $request"))

    fun getAll(name: EntityName): Mono<DdlPage<Entity>> =
        definitions
            .list(type, parent(name))
            .onErrorResume(NotFound::class.java) { Mono.just(emptyList()) }
            .map { found -> DdlPage(found.size.toLong(), found.map(::entity)) }

    fun getSingle(name: EntityName): Mono<Entity> =
        path(name).let { (database, item) -> definitions.get(type, database, item) }.map(::entity).onErrorResume(NotFound::class.java) { Mono.empty() }

    companion object {
        const val DEFAULT_METADATA_LIMIT = 1_000
    }
}

class ServiceDdlService(
    definitions: Definitions,
) : DdlService<ServiceEntity, ServiceCreateRequest, ServiceUpdateRequest, ServiceDeleteRequest, Database>(definitions, Database::class.java) {
    override fun path(name: EntityName) = name.nameNotNull to null

    override fun parent(name: EntityName) = null

    override fun definition(
        name: EntityName,
        request: ServiceCreateRequest,
    ) = Database(name.nameNotNull, request.desc)

    override fun patch(
        name: EntityName,
        request: ServiceUpdateRequest,
    ): Mono<Map<String, Any?>> = Mono.just(mapOf("active" to request.active, "description" to request.desc))

    override fun entity(definition: Database) = ServiceEntity(definition.active, EntityName.fromOrigin(definition.database), definition.description)
}

class AliasDdlService(
    definitions: Definitions,
) : DdlService<AliasEntity, AliasCreateRequest, AliasUpdateRequest, AliasDeleteRequest, Alias>(definitions, Alias::class.java) {
    override fun definition(
        name: EntityName,
        request: AliasCreateRequest,
    ) = Alias(name.service, name.nameNotNull, target(name, request.target), request.desc)

    override fun patch(
        name: EntityName,
        request: AliasUpdateRequest,
    ): Mono<Map<String, Any?>> = Mono.just(mapOf("active" to request.active, "description" to request.desc, "collection" to request.target?.let { target(name, it) }))

    override fun entity(definition: Alias) =
        AliasEntity(definition.active, EntityName(definition.database, definition.alias), definition.description, EntityName(definition.database, definition.collection))

    private fun target(
        name: EntityName,
        target: String,
    ): String = EntityName.of(target).also { if (it.service != name.service) throw UnsupportedOperationException("A v4 alias stays in its database") }.nameNotNull
}

class LabelDdlService(
    private val graph: Graph,
) : DdlService<LabelEntity, LabelCreateRequest, LabelUpdateRequest, LabelDeleteRequest, Collection>(graph.engine.definitions, Collection::class.java) {
    override fun definition(
        name: EntityName,
        request: LabelCreateRequest,
    ) = request.run { LabelEntity(true, name, desc, type, schema, dirType, storage, indices, groups, caches, event, readOnly, mode) }.toV4()

    override fun patch(
        name: EntityName,
        request: LabelUpdateRequest,
    ): Mono<Map<String, Any?>> =
        graph.engine.definitions.get(Collection::class.java, name.service, name.nameNotNull).map { old ->
            val label = old.toV3()
            val schema = label.copy(type = request.type ?: label.type, schema = request.schema ?: label.schema, indices = request.indices ?: label.indices).toV4()
            mapOf(
                "active" to request.active,
                "description" to request.desc,
                "mode" to request.mode?.toV4(),
                "schema" to json.valueToTree<ObjectNode>(schema)["schema"].takeIf { request.type != null || request.schema != null || request.indices != null },
            )
        }

    override fun entity(definition: Collection) = definition.toV3()
}

/** v4 has no storage definition, a collection names its table. The fixtures only need the call to succeed. */
class StorageDdlService {
    fun create(
        name: EntityName,
        request: StorageCreateRequest,
    ): Mono<DdlStatus<StorageEntity>> =
        Mono.just(DdlStatus(DdlStatus.Status.CREATED, StorageEntity(true, name, request.desc, request.type, request.conf)))

    fun update(
        name: EntityName,
        request: StorageUpdateRequest,
    ): Mono<DdlStatus<StorageEntity>> = Mono.error(UnsupportedOperationException("v4 has no storage definition for $name, $request"))

    fun getAll(name: EntityName): Mono<DdlPage<StorageEntity>> = Mono.error(UnsupportedOperationException("v4 has no storage definition for $name"))
}
