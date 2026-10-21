package io.temporal.demos.novabank.worker;

import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Message;
import io.temporal.api.sdk.v1.WorkflowMetadata;
import io.temporal.demos.novabank.worker.activity.AccountApplicationActivities;
import io.temporal.demos.novabank.worker.activity.AccountApplicationActivitiesImpl;
import io.temporal.demos.novabank.worker.activity.KycActivities;
import io.temporal.demos.novabank.worker.activity.KycActivitiesImpl;
import io.temporal.demos.novabank.worker.workflow.AccountApplicationWorkflow;
import io.temporal.demos.novabank.worker.workflow.AccountApplicationWorkflowImpl;
import io.temporal.demos.novabank.worker.workflow.KycVerificationWorkflow;
import io.temporal.demos.novabank.worker.workflow.KycVerificationWorkflowImpl;
import java.util.HashSet;
import java.util.Set;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.aot.hint.TypeReference;

/**
 * Registers proxy and reflection hints that Spring AOT cannot infer for this Temporal application.
 *
 * <p>This covers the JDK dynamic proxies Temporal builds for workflow and activity stubs at runtime,
 * the Jackson enum-naming strategy instantiated reflectively, the workflow/activity types Temporal
 * instantiates and invokes reflectively, and the protobuf messages of the built-in workflow
 * metadata query reply. The Jackson payload models are registered via
 * {@code @RegisterReflectionForBinding} on {@link NativeConfig}.
 *
 * <p>Lambda serialization for {@code Async.function} is registered in the static
 * {@code META-INF/native-image/io.temporal.demos.novabank/novabank-worker-lambda-serialization/reachability-metadata.json}
 * instead, because Spring's {@code LambdaHint} cannot be marked serializable.
 */
class NativeRuntimeHints implements RuntimeHintsRegistrar {
    @Override
    public void registerHints(RuntimeHints hints, ClassLoader classLoader) {
        // These JDK dynamic proxy interface combinations were captured from the Temporal SDK at
        // runtime via the GraalVM native-image tracing agent. Activity and child workflow stubs are
        // composite proxies that also implement internal SDK marker interfaces, which is why the
        // marker types are referenced by name rather than imported.
        hints.proxies()
                .registerJdkProxy(
                        TypeReference.of(
                                "io.temporal.demos.novabank.worker.activity.AccountApplicationActivities"),
                        TypeReference.of("io.temporal.internal.sync.AsyncInternal$AsyncMarker"));
        hints.proxies()
                .registerJdkProxy(
                        TypeReference.of(
                                "io.temporal.demos.novabank.worker.activity.KycActivities"),
                        TypeReference.of("io.temporal.internal.sync.AsyncInternal$AsyncMarker"));
        hints.proxies()
                .registerJdkProxy(
                        TypeReference.of(
                                "io.temporal.demos.novabank.worker.workflow.KycVerificationWorkflow"),
                        TypeReference.of("io.temporal.internal.sync.StubMarker"),
                        TypeReference.of("io.temporal.internal.sync.AsyncInternal$AsyncMarker"));
        hints.proxies()
                .registerJdkProxy(
                        TypeReference.of("io.temporal.client.schedules.ScheduleClient"));

        // The workflow/activity types Temporal instantiates and invokes reflectively at runtime.
        registerForReflection(
                hints,
                AccountApplicationWorkflowImpl.class,
                KycVerificationWorkflowImpl.class,
                AccountApplicationWorkflow.class,
                KycVerificationWorkflow.class,
                AccountApplicationActivities.class,
                KycActivities.class,
                AccountApplicationActivitiesImpl.class,
                KycActivitiesImpl.class);

        // The SDK serializes the __temporal_workflow_metadata reply (read by the Temporal UI for
        // "current details") with protobuf's JsonFormat, which looks up the public accessors of
        // each message and its Builder reflectively. The Temporal native-image metadata does not
        // cover them. It is the only protobuf query reply: __stack_trace returns a plain string
        // and the Java SDK does not implement __enhanced_stack_trace. Walking the descriptor
        // rather than listing the nested types covers a message type added by a future SDK, but
        // not enum types (the reply has no enum fields today).
        registerProtobufMessageForReflection(hints, WorkflowMetadata.getDefaultInstance());
    }

    private static void registerForReflection(RuntimeHints hints, Class<?>... types) {
        for (var type : types) {
            hints.reflection()
                    .registerType(
                            type,
                            MemberCategory.INVOKE_DECLARED_CONSTRUCTORS,
                            MemberCategory.INVOKE_DECLARED_METHODS);
        }
    }

    private static void registerProtobufMessageForReflection(RuntimeHints hints, Message message) {
        registerProtobufMessageForReflection(hints, message, new HashSet<>());
    }

    private static void registerProtobufMessageForReflection(
            RuntimeHints hints, Message message, Set<Class<?>> visited) {
        var messageClass = message.getClass();
        // Already visited: stops the walk on recursive or shared message types.
        if (!visited.add(messageClass)) {
            return;
        }
        var builder = message.newBuilderForType();
        hints.reflection().registerType(messageClass, MemberCategory.INVOKE_PUBLIC_METHODS);
        hints.reflection().registerType(builder.getClass(), MemberCategory.INVOKE_PUBLIC_METHODS);

        for (var field : message.getDescriptorForType().getFields()) {
            if (field.getJavaType() == FieldDescriptor.JavaType.MESSAGE) {
                var fieldMessage = builder.newBuilderForField(field).getDefaultInstanceForType();
                registerProtobufMessageForReflection(hints, fieldMessage, visited);
            }
        }
    }
}
