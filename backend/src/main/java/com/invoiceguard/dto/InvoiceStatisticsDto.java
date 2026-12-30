package com.invoiceguard.dto;

/**
 * Aggregated invoice counts computed directly from the PostgreSQL database.
 */
public class InvoiceStatisticsDto {

    private long totalInvoices;
    private long uploaded;
    private long processing;
    private long needsReview;
    private long readyForApproval;
    private long approved;
    private long duplicates;
    private long rejected;
    private long extractionFailed;

    public InvoiceStatisticsDto() {
    }

    public long getTotalInvoices() {
        return totalInvoices;
    }

    public void setTotalInvoices(long totalInvoices) {
        this.totalInvoices = totalInvoices;
    }

    public long getUploaded() {
        return uploaded;
    }

    public void setUploaded(long uploaded) {
        this.uploaded = uploaded;
    }

    public long getProcessing() {
        return processing;
    }

    public void setProcessing(long processing) {
        this.processing = processing;
    }

    public long getNeedsReview() {
        return needsReview;
    }

    public void setNeedsReview(long needsReview) {
        this.needsReview = needsReview;
    }

    public long getReadyForApproval() {
        return readyForApproval;
    }

    public void setReadyForApproval(long readyForApproval) {
        this.readyForApproval = readyForApproval;
    }

    public long getApproved() {
        return approved;
    }

    public void setApproved(long approved) {
        this.approved = approved;
    }

    public long getDuplicates() {
        return duplicates;
    }

    public void setDuplicates(long duplicates) {
        this.duplicates = duplicates;
    }

    public long getRejected() {
        return rejected;
    }

    public void setRejected(long rejected) {
        this.rejected = rejected;
    }

    public long getExtractionFailed() {
        return extractionFailed;
    }

    public void setExtractionFailed(long extractionFailed) {
        this.extractionFailed = extractionFailed;
    }
}
