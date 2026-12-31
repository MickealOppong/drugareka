
package com.pages.dto;


import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class InvoicePageResponse{


   private List<ServiceInvoiceResponse> invoiceList;
   private int totalPages;
   private long totalElements;
   private int pageSize;
   private int page;
   private int accumulatedItems;
}
