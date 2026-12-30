package com.invoiceguard.repository;

import com.invoiceguard.entity.InvoiceItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Repository for accessing and managing line items belonging to invoices.
 */
@Repository
public interface InvoiceItemRepository extends JpaRepository<InvoiceItem, Long> {

    // Find all line items belonging to the given invoice ID
    List<InvoiceItem> findByInvoiceId(Long invoiceId);

    // Delete all line items belonging to the given invoice ID (must be called within a transaction)
    void deleteByInvoiceId(Long invoiceId);
}
