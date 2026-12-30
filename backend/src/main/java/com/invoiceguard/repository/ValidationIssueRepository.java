package com.invoiceguard.repository;

import com.invoiceguard.entity.ValidationIssue;
import com.invoiceguard.enums.ValidationSeverity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Repository for accessing validation issues detected on invoices.
 */
@Repository
public interface ValidationIssueRepository extends JpaRepository<ValidationIssue, Long> {

    // Find all validation issues (resolved and unresolved) for a given invoice
    List<ValidationIssue> findByInvoiceId(Long invoiceId);

    // Find only unresolved validation issues for a given invoice
    List<ValidationIssue> findByInvoiceIdAndResolvedFalse(Long invoiceId);

    // Find validation issues for a given invoice filtered by severity level
    List<ValidationIssue> findByInvoiceIdAndSeverity(Long invoiceId, ValidationSeverity severity);

    /**
     * Checks whether the specified invoice has at least one unresolved ERROR-level issue.
     */
    @Query("""
        SELECT CASE WHEN COUNT(vi) > 0 THEN true ELSE false END
        FROM ValidationIssue vi
        WHERE vi.invoice.id = :invoiceId
          AND vi.severity = com.invoiceguard.enums.ValidationSeverity.ERROR
          AND vi.resolved = false
        """)
    boolean existsUnresolvedErrorsByInvoiceId(@Param("invoiceId") Long invoiceId);
}
