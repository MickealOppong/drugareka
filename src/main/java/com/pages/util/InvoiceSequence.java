package com.pages.util;

import jakarta.persistence.*;
import lombok.*;

@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "invoice_sequences")
public class InvoiceSequence extends LogEntity{

    @Id
    private Integer year;

    @Column(nullable = false)
    private Long lastNumber;
}