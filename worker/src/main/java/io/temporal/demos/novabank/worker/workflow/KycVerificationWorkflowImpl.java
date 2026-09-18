package io.temporal.demos.novabank.worker.workflow;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.demos.novabank.worker.activity.KycActivities;
import io.temporal.demos.novabank.worker.model.KycRequest;
import io.temporal.demos.novabank.worker.model.KycResult;
import io.temporal.spring.boot.WorkflowImpl;
import io.temporal.workflow.Workflow;

import java.time.Duration;

@WorkflowImpl(taskQueues = "novabank")
public class KycVerificationWorkflowImpl implements KycVerificationWorkflow {
    private static final ActivityOptions ACTIVITY_OPTIONS = ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofSeconds(30))
            .setRetryOptions(RetryOptions.newBuilder()
                    .build())
            .build();

    @Override
    public KycResult run(KycRequest request) {
        final var applicant = request.firstName() + " " + request.lastName();
        final var document = request.idType().displayName();
        Workflow.setCurrentDetails("Verifying **" + document + "** for " + applicant
                + "\n\n_Waiting on the KYC provider…_\n");

        final var result = activities("Verify " + document + " document")
                .verifyIdentityDocument(request);

        Workflow.setCurrentDetails(result.approved()
                ? "Identity **approved** for " + applicant + "\n"
                : failureDetails(applicant, result.reason()));
        return result;
    }

    private static String failureDetails(String applicant, String reason) {
        final var details = new StringBuilder("Identity check **failed** for ").append(applicant);
        if (reason != null && !reason.isBlank()) {
            details.append(": ").append(reason);
        }
        return details.append("\n").toString();
    }

    private KycActivities activities(String summary) {
        return Workflow.newActivityStub(KycActivities.class,
                ActivityOptions.newBuilder(ACTIVITY_OPTIONS).setSummary(summary).build());
    }
}
