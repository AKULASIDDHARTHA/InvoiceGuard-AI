package com.invoiceguard.repository;

import com.invoiceguard.entity.AuditLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Repository for reading and recording invoice audit trail entries.
 */
@Repository
public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    // Find audit logs for a given invoice ordered from newest to oldest
    List<AuditLog> findByInvoiceIdOrderByCreatedAtDesc(Long invoiceId);

    // Find audit logs for a given invoice in chronological order (oldest to newest)
    List<AuditLog> findByInvoiceIdOrderByCreatedAtAscIdAsc(Long invoiceId);

    // Find all audit logs matching a specific action name (e.g., UPLOADED, APPROVED)
    List<AuditLog> findByAction(String action);
}
