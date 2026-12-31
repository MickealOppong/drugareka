package com.pages.service;

import com.pages.repository.InvoiceSequenceRepo;
import com.pages.util.InvoiceSequence;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Year;

@Service
@RequiredArgsConstructor
public class InvoiceSequenceService {

    private final InvoiceSequenceRepo repository;

    @Transactional
    public String nextInvoiceNumber() {

        int year = Year.now().getValue();

        InvoiceSequence sequence = repository.findByYearForUpdate(year)
                .orElseGet(() -> repository.saveAndFlush(
                        InvoiceSequence.builder()
                                .year(year)
                                .lastNumber(0L)
                                .build()
                ));

        sequence.setLastNumber(sequence.getLastNumber() + 1);

        repository.save(sequence);

        return String.format(
                "FV/%d/%05d",
                year,
                sequence.getLastNumber()
        );
    }
}
