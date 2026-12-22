package com.kakao.actionbase.server

import com.kakao.actionbase.engine.Conflict
import com.kakao.actionbase.engine.NotFound
import com.kakao.actionbase.engine.Unavailable
import com.kakao.actionbase.engine.data.Origin
import com.kakao.actionbase.engine.ulid
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression
import org.springframework.context.annotation.Configuration
import org.springframework.core.MethodParameter
import org.springframework.core.codec.CodecException
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.reactive.BindingContext
import org.springframework.web.reactive.config.WebFluxConfigurer
import org.springframework.web.reactive.result.method.HandlerMethodArgumentResolver
import org.springframework.web.reactive.result.method.annotation.ArgumentResolverConfigurer
import org.springframework.web.server.MissingRequestValueException
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.ServerWebInputException
import reactor.core.publisher.Mono
import tools.jackson.core.JacksonException
import tools.jackson.databind.exc.InvalidFormatException
import tools.jackson.databind.exc.MismatchedInputException
import tools.jackson.databind.exc.UnrecognizedPropertyException

@RestController
@ConditionalOnExpression("!'\${actionbase.role}'.equalsIgnoreCase('data')")
annotation class ControlPlane

@RestController
@ConditionalOnExpression("!'\${actionbase.role}'.equalsIgnoreCase('control')")
annotation class DataPlane

@Configuration
class Web : WebFluxConfigurer {
    override fun configureArgumentResolvers(configurer: ArgumentResolverConfigurer) = configurer.addCustomResolver(OriginResolver)
}

object OriginResolver : HandlerMethodArgumentResolver {
    override fun supportsParameter(parameter: MethodParameter): Boolean = parameter.parameterType == Origin::class.java

    override fun resolveArgument(
        parameter: MethodParameter,
        context: BindingContext,
        exchange: ServerWebExchange,
    ): Mono<Any> =
        exchange.request.headers.let {
            Mono.just(Origin(it.getFirst("X-Actor-ID") ?: "anonymous", it.getFirst("X-Request-ID") ?: ulid()))
        }
}

data class Failure(
    val error: Detail,
) {
    data class Detail(
        val code: String,
        val message: String,
    )
}

@RestControllerAdvice
class Failures {
    @ExceptionHandler
    fun handle(error: Throwable): ResponseEntity<Failure> =
        when (error) {
            is NotFound -> failure(HttpStatus.NOT_FOUND, error)
            is Conflict -> failure(HttpStatus.CONFLICT, error)
            is Unavailable -> failure(HttpStatus.SERVICE_UNAVAILABLE, error)
            is ServerWebInputException, is CodecException, is JacksonException -> failure(HttpStatus.BAD_REQUEST, error.root())
            is IllegalArgumentException -> failure(HttpStatus.BAD_REQUEST, error)
            is ResponseStatusException -> failure(error.statusCode, error)
            else -> failure(HttpStatus.INTERNAL_SERVER_ERROR, error).also { log.error("Request failed", error) }
        }

    private fun failure(
        status: HttpStatusCode,
        error: Throwable,
    ): ResponseEntity<Failure> =
        ResponseEntity.status(status).body(
            Failure(Failure.Detail(HttpStatus.valueOf(status.value()).name.lowercase(), error.message() ?: error.toString())),
        )

    private fun Throwable.message(): String? =
        when (this) {
            is UnrecognizedPropertyException -> "Unknown field '$propertyName'"
            is InvalidFormatException -> "'$field' cannot be '$value'"
            is MismatchedInputException -> "'$field' is missing or has the wrong shape"
            is JacksonException -> originalMessage
            is MissingRequestValueException -> reason
            is ServerWebInputException, is CodecException -> "The body is missing or cannot be read"
            is ResponseStatusException -> reason ?: HttpStatus.valueOf(statusCode.value()).reasonPhrase
            else -> message
        }

    private val JacksonException.field: String
        get() = path.mapNotNull { it.propertyName }.joinToString(".").ifEmpty { "body" }

    private fun Throwable.root(): Throwable = generateSequence(this) { it.cause }.last()

    private companion object {
        val log = LoggerFactory.getLogger(Failures::class.java)
    }
}
