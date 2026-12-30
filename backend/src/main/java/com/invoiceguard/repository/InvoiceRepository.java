package com.invoiceguard.repository;

import com.invoiceguard.entity.Invoice;
import com.invoiceguard.enums.InvoiceStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Repository for accessing and querying Invoice records.
 *
 * Note: Duplicate lookup methods here are preliminary application-level checks.
 * Database-level protection for approved (normalizedVendorName, normalizedInvoiceNumber)
 * combinations will be enforced separately with a PostgreSQL partial unique index
 * during the approval phase.
 */
@Repository
public interface InvoiceRepository extends JpaRepository<Invoice, Long> {

    // Find all invoices currently in a given workflow status
    List<Invoice> findByStatus(InvoiceStatus status);

    // Find invoices by status with pagination and sorting support
    Page<Invoice> findByStatus(InvoiceStatus status, Pageable pageable);

    // Find all invoices sharing the same file hash (returns List because duplicates are recorded)
    List<Invoice> findByFileHash(String fileHash);

    // Find invoices matching both normalized vendor name and normalized invoice number
    List<Invoice> findByNormalizedVendorNameAndNormalizedInvoiceNumber(
            String normalizedVendorName,
            String normalizedInvoiceNumber
    );

    /**
     * Checks whether another APPROVED invoice already exists with the same normalized
     * vendor name and normalized invoice number, excluding the specified invoice ID.
     * Passing a null excludeId checks against all approved invoices (useful before first save).
     */
    @Query("""
        SELECT CASE WHEN COUNT(i) > 0 THEN true ELSE false END
        FROM Invoice i
        WHERE i.status = com.invoiceguard.enums.InvoiceStatus.APPROVED
          AND i.normalizedVendorName = :normalizedVendorName
          AND i.normalizedInvoiceNumber = :normalizedInvoiceNumber
          AND (:excludeId IS NULL OR i.id <> :excludeId)
        """)
    boolean existsApprovedDuplicate(
            @Param("normalizedVendorName") String normalizedVendorName,
            @Param("normalizedInvoiceNumber") String normalizedInvoiceNumber,
            @Param("excludeId") Long excludeId
    );

    /**
     * Finds potentially duplicate invoices matching the same normalized vendor name,
     * total amount, currency (case-insensitive), and invoice date, excluding the current invoice.
     * Passing a null excludeId checks across all existing invoices.
     */
    @Query("""
        SELECT i
        FROM Invoice i
        WHERE i.normalizedVendorName = :normalizedVendorName
          AND i.totalAmount = :totalAmount
          AND UPPER(i.currency) = UPPER(:currency)
          AND i.invoiceDate = :invoiceDate
          AND (:excludeId IS NULL OR i.id <> :excludeId)
        ORDER BY i.createdAt DESC
        """)
    List<Invoice> findPotentialDuplicates(
            @Param("normalizedVendorName") String normalizedVendorName,
            @Param("totalAmount") BigDecimal totalAmount,
            @Param("currency") String currency,
            @Param("invoiceDate") LocalDate invoiceDate,
            @Param("excludeId") Long excludeId
    );

    /**
     * Case-insensitive substring search across vendorName and invoiceNumber with pagination.
     * COALESCE prevents null fields from breaking the string comparison.
     */
    @Query("""
        SELECT i
        FROM Invoice i
        WHERE LOWER(COALESCE(i.vendorName, '')) LIKE LOWER(CONCAT('%', :keyword, '%'))
           OR LOWER(COALESCE(i.invoiceNumber, '')) LIKE LOWER(CONCAT('%', :keyword, '%'))
        """)
    Page<Invoice> searchByVendorOrInvoiceNumber(
            @Param("keyword") String keyword,
            Pageable pageable
    );

    /**
     * Filtered and paginated search by optional status and keyword (vendor name or invoice number).
     * Pass empty string "" when no keyword filter is applied to avoid PostgreSQL null-parameter typing issues.
     */
    @Query("""
        SELECT i
        FROM Invoice i
        WHERE (:status IS NULL OR i.status = :status)
          AND (
              :keyword = ''
              OR LOWER(COALESCE(i.vendorName, '')) LIKE LOWER(CONCAT('%', :keyword, '%'))
              OR LOWER(COALESCE(i.invoiceNumber, '')) LIKE LOWER(CONCAT('%', :keyword, '%'))
          )
        """)
    Page<Invoice> findByStatusAndKeyword(
            @Param("status") InvoiceStatus status,
            @Param("keyword") String keyword,
            Pageable pageable
    );

    // Count how many invoices are currently in the given status
    long countByStatus(InvoiceStatus status);

    // Retrieve all invoices ordered from newest to oldest
    List<Invoice> findAllByOrderByCreatedAtDesc();

    // Retrieve invoices ordered from newest to oldest with pagination support
    Page<Invoice> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
