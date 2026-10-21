package io.temporal.demos.novabank.worker.workflow;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.common.SearchAttributeKey;
import io.temporal.demos.novabank.worker.activity.AccountApplicationActivities;
import io.temporal.demos.novabank.worker.model.*;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.WorkflowImpl;
import io.temporal.workflow.Async;
import io.temporal.workflow.ChildWorkflowOptions;
import io.temporal.workflow.Promise;
import io.temporal.workflow.TimerOptions;
import io.temporal.workflow.Workflow;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

@WorkflowImpl(taskQueues = "novabank")
public class AccountApplicationWorkflowImpl implements AccountApplicationWorkflow {
    private static final Duration ABANDONMENT_TIMEOUT = Duration.ofMinutes(3);
    private static final SearchAttributeKey<String> REVIEW_STATUS =
            SearchAttributeKey.forKeyword("ReviewStatus");
    private static final SearchAttributeKey<String> KYC_STATUS =
            SearchAttributeKey.forKeyword("KycStatus");
    private static final SearchAttributeKey<String> APPLICANT_NAME =
            SearchAttributeKey.forText("ApplicantName");
    private static final ActivityOptions ACTIVITY_OPTIONS = ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofSeconds(30))
            .setRetryOptions(RetryOptions.newBuilder()
                    .setMaximumAttempts(3)
                    .build())
            .build();

    private String applicationId;
    private PersonalInfoData page1Data;
    private AddressData page2Data;
    private FinancialData page3Data;
    private boolean finalSubmitted;
    private int pageOverride;
    private ReviewDecision reviewDecision;
    private FormState.Status formStatus = FormState.Status.IN_PROGRESS;
    private KycInfo.Status kycStatus = KycInfo.Status.PENDING;
    private String kycError;
    private int kycVersion;
    private boolean kycRestart;
    private Promise<KycResult> latestKycPromise;
    private long lastActivityTime;

    @Override
    public ApplicationResult run(String applicationId) {
        this.applicationId = applicationId;
        this.lastActivityTime = Workflow.currentTimeMillis();

        Workflow.upsertTypedSearchAttributes(
                REVIEW_STATUS.valueSet(formStatus.label()),
                KYC_STATUS.valueSet(kycStatus.label()));
        updateProgressDetails();

        // Abandonment timer: resets on every form activity
        Async.procedure(() -> {
            while (formStatus == FormState.Status.IN_PROGRESS && !finalSubmitted) {
                long deadline = lastActivityTime + ABANDONMENT_TIMEOUT.toMillis();
                long remaining = deadline - Workflow.currentTimeMillis();
                if (remaining > 0) {
                    Workflow.newTimer(Duration.ofMillis(remaining), TimerOptions.newBuilder()
                            .setSummary("Abandonment timeout: %d min without form activity"
                                    .formatted(ABANDONMENT_TIMEOUT.toMinutes()))
                            .build()).get();
                }
                // If no new activity happened while the timer was running, abandon
                if (Workflow.currentTimeMillis() - lastActivityTime >= ABANDONMENT_TIMEOUT.toMillis()
                        && formStatus == FormState.Status.IN_PROGRESS && !finalSubmitted) {
                    formStatus = FormState.Status.ABANDONED;
                    Workflow.upsertTypedSearchAttributes(REVIEW_STATUS.valueSet(formStatus.label()));
                    updateProgressDetails();
                    if (page1Data != null) {
                        activities("Email applicant: application abandoned").sendEmail(new EmailRequest(
                                page1Data.email(),
                                EmailRequest.Template.APPLICATION_ABANDONED,
                                buildContext()));
                    }
                    return;
                }
            }
        });

        // Wait for page 1
        Workflow.await(() -> page1Data != null || formStatus == FormState.Status.ABANDONED);
        throwIfAbandoned();

        // Start KYC verification as child workflow
        startKycVerification();

        // Watch for identity changes and re-trigger KYC
        Async.procedure(() -> {
            while (formStatus == FormState.Status.IN_PROGRESS) {
                Workflow.await(() -> kycRestart || formStatus != FormState.Status.IN_PROGRESS);
                if (kycRestart) {
                    kycRestart = false;
                    startKycVerification();
                }
            }
        });

        Workflow.upsertTypedSearchAttributes(
                APPLICANT_NAME.valueSet(applicantFullName()));

        // Wait for page 2
        Workflow.await(() -> page2Data != null || formStatus == FormState.Status.ABANDONED);
        throwIfAbandoned();

        // Wait for page 3
        Workflow.await(() -> page3Data != null || formStatus == FormState.Status.ABANDONED);
        throwIfAbandoned();

        // Wait for final submission
        Workflow.await(() -> finalSubmitted || formStatus == FormState.Status.ABANDONED);
        throwIfAbandoned();

        // Ensure KYC is resolved before proceeding
        latestKycPromise.get();

        // Transition to PendingReview and notify reviewer
        formStatus = FormState.Status.PENDING_REVIEW;
        Workflow.upsertTypedSearchAttributes(REVIEW_STATUS.valueSet(formStatus.label()));
        updateProgressDetails();
        activities("Notify compliance officer: review pending").notifyReviewer(applicationId);

        // Wait for human review decision
        Workflow.await(() -> reviewDecision != null || formStatus == FormState.Status.ABANDONED);
        throwIfAbandoned();

        // Process decision
        if (reviewDecision.outcome() == ReviewDecision.Outcome.APPROVED) {
            formStatus = FormState.Status.APPROVED;
            Workflow.upsertTypedSearchAttributes(REVIEW_STATUS.valueSet(formStatus.label()));
            updateProgressDetails();
            activities("Open the NovaBank account").createBankAccount(applicationId);
            activities("Email applicant: application approved").sendEmail(new EmailRequest(
                    page1Data.email(),
                    EmailRequest.Template.APPLICATION_APPROVED,
                    buildContext()));
        } else {
            formStatus = FormState.Status.REJECTED;
            Workflow.upsertTypedSearchAttributes(REVIEW_STATUS.valueSet(formStatus.label()));
            updateProgressDetails();
            activities("Email applicant: application rejected").sendEmail(new EmailRequest(
                    page1Data.email(),
                    EmailRequest.Template.APPLICATION_REJECTED,
                    buildContext()));
        }

        return new ApplicationResult(formStatus, page1Data.firstName(), page1Data.lastName(), page1Data.email());
    }

    @Override
    public void submitPage1(PersonalInfoData data) {
        this.lastActivityTime = Workflow.currentTimeMillis();
        if (page1Data != null && identityChanged(page1Data, data)) {
            kycRestart = true;
        }
        this.page1Data = data;
        this.pageOverride = 2;
        updateProgressDetails();
    }

    @Override
    public void submitPage2(AddressData data) {
        this.lastActivityTime = Workflow.currentTimeMillis();
        this.page2Data = data;
        this.pageOverride = 3;
        updateProgressDetails();
    }

    @Override
    public void submitPage3(FinancialData data) {
        this.lastActivityTime = Workflow.currentTimeMillis();
        this.page3Data = data;
        this.pageOverride = 4;
        updateProgressDetails();
    }

    @Override
    public void submitFinalForm() {
        this.lastActivityTime = Workflow.currentTimeMillis();
        this.finalSubmitted = true;
        this.pageOverride = 0;
        updateProgressDetails();
    }

    @Override
    public void submitReviewDecision(ReviewDecision decision) {
        this.reviewDecision = decision;
    }

    @Override
    public void goToPage(int page) {
        this.lastActivityTime = Workflow.currentTimeMillis();
        this.pageOverride = page;
        updateProgressDetails();
    }

    private void startKycVerification() {
        final var version = ++kycVersion;
        kycStatus = KycInfo.Status.PENDING;
        kycError = null;
        Workflow.upsertTypedSearchAttributes(KYC_STATUS.valueSet(kycStatus.label()));

        final var kycWorkflowId = "kyc-verification-" + applicationId + "-" + version;
        final var kycWorkflow = Workflow.newChildWorkflowStub(
                KycVerificationWorkflow.class,
                ChildWorkflowOptions.newBuilder()
                        .setWorkflowId(kycWorkflowId)
                        .setStaticSummary("KYC verification attempt %d for %s"
                                .formatted(version, truncatedForSummary(applicantFullName())))
                        .setStaticDetails("""
                                - **Application:** %s
                                - **Applicant:** %s
                                - **Document:** %s
                                - **Attempt:** %d""".formatted(
                                applicationId,
                                applicantFullName(),
                                page1Data.idType().displayName(),
                                version))
                        .build());
        final var kycRequest = new KycRequest(
                page1Data.firstName(),
                page1Data.lastName(),
                page1Data.idType(),
                page1Data.idNumber(),
                page1Data.dateOfBirth());
        // Native image: registered in lambda-serialization metadata so the child starts synchronously, as on the JVM.
        latestKycPromise = Async.function(kycWorkflow::run, kycRequest);

        latestKycPromise.thenApply(kycResult -> {
            if (version != kycVersion) return null;
            if (kycResult.approved()) {
                kycStatus = KycInfo.Status.APPROVED;
            } else {
                kycStatus = KycInfo.Status.FAILED;
                kycError = kycResult.reason();
            }
            Workflow.upsertTypedSearchAttributes(KYC_STATUS.valueSet(kycStatus.label()));
            updateProgressDetails();
            return null;
        });

        // A restart happens in the same workflow task as the signal that triggered it, and only
        // the last details published in a task are kept — so republish them here, last, to avoid
        // advertising the verdict of the previous attempt next to a pending KYC status.
        updateProgressDetails();
    }

    // A static summary must stay a short single line (200 bytes), and the applicant name is
    // free-form input: cap it at a length that cannot overflow the sentence around it.
    private static String truncatedForSummary(String applicantName) {
        final var maxLength = 40;
        return applicantName.length() <= maxLength
                ? applicantName
                : applicantName.substring(0, maxLength) + "…";
    }

    private AccountApplicationActivities activities(String summary) {
        return Workflow.newActivityStub(AccountApplicationActivities.class,
                ActivityOptions.newBuilder(ACTIVITY_OPTIONS).setSummary(summary).build());
    }

    // Progress tracker shown in the Temporal UI: derived from workflow state only, so it stays
    // deterministic across replays.
    private void updateProgressDetails() {
        final var details = new StringBuilder();
        if (page1Data != null) {
            // Blank line: Markdown would otherwise join this line with the status line.
            details.append("**Applicant:** ").append(applicantFullName()).append("\n\n");
        }
        details.append("**Status:** ").append(statusText(formStatus))
                .append(" — **KYC:** ").append(kycStatusText(kycStatus)).append("\n\n")
                .append("Form — page ").append(currentPage()).append(" of 4:\n\n")
                .append(checklistItem(1, "Personal information", page1Data != null))
                .append(checklistItem(2, "Address", page2Data != null))
                .append(checklistItem(3, "Financial details", page3Data != null))
                .append(checklistItem(4, "Review & submit", finalSubmitted))
                .append("\n").append(progressFooter()).append("\n");
        Workflow.setCurrentDetails(details.toString());
    }

    // Temporal's Markdown renderer has no support for GFM task lists: it would print "[x]" and
    // "[ ]" verbatim, so each step carries an emoji marker inside a plain bullet list instead.
    private static String checklistItem(int number, String label, boolean done) {
        return "- " + (done ? "✅" : "⬜") + " " + number + ". " + label + "\n";
    }

    // Prose for the UI, unlike label() which feeds the search attributes.
    private static String statusText(FormState.Status status) {
        return switch (status) {
            case IN_PROGRESS -> "In progress";
            case PENDING_REVIEW -> "Pending review";
            case APPROVED -> "Approved";
            case REJECTED -> "Rejected";
            case ABANDONED -> "Abandoned";
        };
    }

    private static String kycStatusText(KycInfo.Status status) {
        return switch (status) {
            case PENDING -> "Pending";
            case APPROVED -> "Approved";
            case FAILED -> "Failed";
            case REVIEW_NEEDED -> "Review needed";
        };
    }

    private String progressFooter() {
        return switch (formStatus) {
            case IN_PROGRESS, PENDING_REVIEW -> "_Next:_ " + nextStep();
            case APPROVED -> outcome("the NovaBank account has been opened");
            case REJECTED -> outcome("the application was rejected");
            case ABANDONED -> outcome("the application was abandoned after %d minutes without form activity"
                    .formatted(ABANDONMENT_TIMEOUT.toMinutes()));
        };
    }

    private String nextStep() {
        if (page1Data == null) {
            return "waiting for the personal information page";
        }
        if (page2Data == null) {
            return "waiting for the address page";
        }
        if (page3Data == null) {
            return "waiting for the financial details page";
        }
        if (!finalSubmitted) {
            return "waiting for the final submission";
        }
        if (formStatus == FormState.Status.IN_PROGRESS && kycStatus == KycInfo.Status.PENDING) {
            return "waiting for KYC verification to complete";
        }
        return "waiting for a compliance officer decision";
    }

    private String outcome(String summary) {
        final var footer = new StringBuilder("_Outcome:_ ").append(summary).append(".");
        // The officer's note is optional, and the backoffice always signals a reason field.
        if (reviewDecision != null && hasText(reviewDecision.reason())) {
            footer.append(" Note: ").append(singleLine(reviewDecision.reason()));
        }
        if (kycStatus == KycInfo.Status.FAILED && hasText(kycError)) {
            footer.append(" KYC failed: ").append(kycError);
        }
        return footer.toString();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    // Free-text notes must not break the details layout with their own line breaks.
    private static String singleLine(String text) {
        return text.replaceAll("\\s+", " ").trim();
    }

    private void throwIfAbandoned() {
        if (formStatus == FormState.Status.ABANDONED) {
            throw ApplicationFailure.newNonRetryableFailure(
                    "Application abandoned due to inactivity",
                    FormState.Status.ABANDONED.label(),
                    new ApplicationResult(formStatus));
        }
    }

    private boolean identityChanged(PersonalInfoData prev, PersonalInfoData next) {
        return !Objects.equals(prev.idType(), next.idType())
                || !Objects.equals(prev.idNumber(), next.idNumber())
                || !Objects.equals(prev.nationality(), next.nationality());
    }

    @Override
    public FormState getFormState() {
        final var kycWorkflowId = applicationId != null ? "kyc-verification-" + applicationId + "-" + kycVersion : null;
        final var kycInfo = switch (kycStatus) {
            case PENDING -> KycInfo.pending(kycWorkflowId);
            case APPROVED -> KycInfo.approved(kycWorkflowId);
            default -> KycInfo.failed(kycWorkflowId, kycError);
        };

        return new FormState(
                currentPage(),
                formStatus,
                page1Data,
                page2Data,
                page3Data,
                finalSubmitted,
                kycInfo,
                reviewDecision);
    }

    private int currentPage() {
        if (pageOverride > 0) return pageOverride;
        if (finalSubmitted) return 4;
        if (page3Data != null) return 4;
        if (page2Data != null) return 3;
        if (page1Data != null) return 2;
        return 1;
    }

    private String applicantFullName() {
        return page1Data != null
                ? page1Data.firstName() + " " + page1Data.lastName()
                : "Applicant";
    }

    private Map<String, String> buildContext() {
        return Map.of(
                "applicantName", applicantFullName(),
                "applicationId", applicationId);
    }
}
