package com.pages.controller;

import com.pages.dto.ListPageShipment;
import com.pages.dto.ResponseDto;
import com.pages.dto.ShipmentRequest;
import com.pages.service.ShipmentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@Slf4j
@RequestMapping("/api/shipment")
@RestController
public class ShipmentController {

    private final ShipmentService shipmentService;

    public ShipmentController(ShipmentService shipmentService) {
        this.shipmentService = shipmentService;
    }


    @GetMapping("/shipments")
    public ListPageShipment myShipment(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "1")Integer page,
                                       @RequestParam(defaultValue = "10") Integer size,String type,String query){
       if(type.equals("ACTUAL")){
           return shipmentService.actualShipments(jwt,page,size,query);
       }else{
           return shipmentService.returnShipments(jwt,page,size);
       }
    }

    @PutMapping("/shipment-status")
    public ResponseDto<Object> updateStatus(@AuthenticationPrincipal Jwt jwt,@RequestBody ShipmentRequest request) {
            return shipmentService.updateShippingStatus(jwt,request);
    }

    @PutMapping("/return-status")
    public ResponseDto<Boolean> updateReturnStatus(@AuthenticationPrincipal Jwt jwt,ShipmentRequest request) {
        return shipmentService.updateReturnShippingStatus(jwt,request);
    }


}
