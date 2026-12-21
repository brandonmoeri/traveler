package com.traveler.mes.reference;

import static com.traveler.mes.reference.ReferenceDtos.*;

import com.traveler.mes.auth.Actor;
import com.traveler.mes.auth.Role;
import com.traveler.mes.auth.User;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ReferenceDataController {
    private final ReferenceDataService service;

    @GetMapping("/stations")
    List<StationView> stations(@Actor({Role.TECHNICIAN, Role.ENGINEER, Role.ADMIN}) User actor) {
        return service.listStations();
    }

    @PostMapping("/stations")
    @ResponseStatus(HttpStatus.CREATED)
    StationView createStation(@Actor(Role.ADMIN) User actor, @Valid @RequestBody StationRequest req) {
        return service.createStation(req, actor);
    }

    @PutMapping("/stations/{id}")
    StationView updateStation(@Actor(Role.ADMIN) User actor, @PathVariable Long id,
                              @Valid @RequestBody StationRequest req) {
        return service.updateStation(id, req, actor);
    }

    @GetMapping("/part-numbers")
    List<PartNumberView> partNumbers(@Actor({Role.TECHNICIAN, Role.ENGINEER, Role.ADMIN}) User actor) {
        return service.listPartNumbers();
    }

    @PostMapping("/part-numbers")
    @ResponseStatus(HttpStatus.CREATED)
    PartNumberView createPartNumber(@Actor(Role.ADMIN) User actor, @Valid @RequestBody PartNumberRequest req) {
        return service.createPartNumber(req, actor);
    }

    @PutMapping("/part-numbers/{id}")
    PartNumberView updatePartNumber(@Actor(Role.ADMIN) User actor, @PathVariable Long id,
                                    @Valid @RequestBody PartNumberRequest req) {
        return service.updatePartNumber(id, req, actor);
    }

    @GetMapping("/products")
    List<ProductView> products(@Actor({Role.ENGINEER, Role.ADMIN}) User actor) {
        return service.listProducts();
    }

    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    ProductView createProduct(@Actor(Role.ADMIN) User actor, @Valid @RequestBody ProductRequest req) {
        return service.createProduct(req, actor);
    }

    @PutMapping("/products/{id}")
    ProductView updateProduct(@Actor(Role.ADMIN) User actor, @PathVariable Long id,
                              @Valid @RequestBody ProductRequest req) {
        return service.updateProduct(id, req, actor);
    }
}
