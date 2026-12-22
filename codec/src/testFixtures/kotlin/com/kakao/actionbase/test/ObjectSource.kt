package com.kakao.actionbase.test

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.MapperFeature
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper
import com.fasterxml.jackson.module.kotlin.kotlinModule
import org.junit.jupiter.api.Named
import org.junit.jupiter.api.extension.ExtensionContext
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.AnnotationBasedArgumentsProvider
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.ArgumentsSource
import org.junit.jupiter.params.support.ParameterDeclarations
import java.lang.reflect.Parameter
import java.util.stream.Stream

@ParameterizedTest(name = "{0}")
@Target(AnnotationTarget.FUNCTION)
annotation class ObjectSourceParameterizedTest

@Target(AnnotationTarget.FUNCTION)
@ArgumentsSource(ObjectSourceProvider::class)
annotation class ObjectSource(
    val value: String = "",
    val file: String = "",
)

val yaml: YAMLMapper =
    YAMLMapper
        .builder()
        .addModule(kotlinModule())
        .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .build()

class ObjectSourceProvider : AnnotationBasedArgumentsProvider<ObjectSource>() {
    override fun provideArguments(
        parameters: ParameterDeclarations,
        context: ExtensionContext,
        source: ObjectSource,
    ): Stream<out Arguments> =
        yaml
            .readTree(source.value.ifEmpty { context.requiredTestClass.getResource("/${source.file}")!!.readText() })
            .map { case ->
                Arguments.of(
                    *context.requiredTestMethod.parameters
                        .map { case.argument(it) }
                        .toTypedArray(),
                )
            }.stream()

    private fun JsonNode.argument(parameter: Parameter): Any? =
        get(parameter.name)
            ?.let { yaml.readValue<Any?>(yaml.treeAsTokens(it), yaml.constructType(parameter.parameterizedType)) }
            ?.let { if (parameter.name == "given") Named.of(get("name").asText(), it) else it }
}
