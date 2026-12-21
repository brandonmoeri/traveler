package com.traveler.mes.reference;

import static com.traveler.mes.reference.ReferenceDtos.*;

import com.traveler.mes.audit.AuditService;
import com.traveler.mes.auth.User;
import com.traveler.mes.common.ApiException;
import com.traveler.mes.common.Nulls;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Admin-managed reference data. Nothing is deleted; set {@code active=false} instead. */
@Service
@RequiredArgsConstructor
@Transactional
public class ReferenceDataService {
    private final StationRepository stations;
    private final PartNumberRepository partNumbers;
    private final ProductRepository products;
    private final AuditService audit;
    private final com.traveler.mes.workorder.SerialNumberService serials;

    // ------------------------------------------------------------------ stations
    @Transactional(readOnly = true)
    public List<StationView> listStations() {
        return stations.findAll(Sort.by("code")).stream().map(StationView::of).toList();
    }

    public StationView createStation(StationRequest req, User actor) {
        if (stations.existsByCode(req.code())) {
            throw ApiException.conflict("DUPLICATE", "Station " + req.code() + " already exists.");
        }
        Station s = new Station();
        apply(s, req);
        stations.save(s);
        audit.record(actor, "station", s.getId(), "created", Map.of("code", s.getCode()));
        return StationView.of(s);
    }

    public StationView updateStation(Long id, StationRequest req, User actor) {
        Station s = station(id);
        if (!s.getCode().equals(req.code()) && stations.existsByCode(req.code())) {
            throw ApiException.conflict("DUPLICATE", "Station " + req.code() + " already exists.");
        }
        apply(s, req);
        audit.record(actor, "station", s.getId(), "updated", Map.of("code", s.getCode(), "active", s.isActive()));
        return StationView.of(s);
    }

    private void apply(Station s, StationRequest req) {
        s.setCode(req.code());
        s.setName(req.name());
        s.setKind(req.kind());
        if (req.active() != null) s.setActive(req.active());
        s.setAutoRetests(req.autoRetests());
    }

    @Transactional(readOnly = true)
    public Station station(Long id) {
        return Nulls.find(stations, id, () -> ApiException.notFound("STATION_NOT_FOUND", "Station " + id + " not found."));
    }

    // ------------------------------------------------------------------ part numbers
    @Transactional(readOnly = true)
    public List<PartNumberView> listPartNumbers() {
        return partNumbers.findAll(Sort.by("pn")).stream().map(PartNumberView::of).toList();
    }

    public PartNumberView createPartNumber(PartNumberRequest req, User actor) {
        if (partNumbers.existsByPn(req.pn())) {
            throw ApiException.conflict("DUPLICATE", "Part number " + req.pn() + " already exists.");
        }
        PartNumber p = new PartNumber();
        apply(p, req);
        partNumbers.save(p);
        audit.record(actor, "part_number", p.getId(), "created", Map.of("pn", p.getPn()));
        return PartNumberView.of(p);
    }

    public PartNumberView updatePartNumber(Long id, PartNumberRequest req, User actor) {
        PartNumber p = Nulls.find(partNumbers, id, () -> ApiException.notFound("PART_NUMBER_NOT_FOUND", "Part number " + id + " not found."));
        if (!p.getPn().equals(req.pn()) && partNumbers.existsByPn(req.pn())) {
            throw ApiException.conflict("DUPLICATE", "Part number " + req.pn() + " already exists.");
        }
        apply(p, req);
        audit.record(actor, "part_number", p.getId(), "updated", Map.of("pn", p.getPn(), "active", p.isActive()));
        return PartNumberView.of(p);
    }

    private void apply(PartNumber p, PartNumberRequest req) {
        p.setPn(req.pn());
        p.setDescription(req.description());
        p.setTracking(req.tracking());
        if (req.active() != null) p.setActive(req.active());
    }

    // ------------------------------------------------------------------ products
    @Transactional(readOnly = true)
    public List<ProductView> listProducts() {
        return products.findAll(Sort.by("pn")).stream().map(ProductView::of).toList();
    }

    public ProductView createProduct(ProductRequest req, User actor) {
        if (products.existsByPn(req.pn())) {
            throw ApiException.conflict("DUPLICATE", "Product " + req.pn() + " already exists.");
        }
        if (products.existsBySerialPrefix(req.serialPrefix())) {
            throw ApiException.conflict("DUPLICATE", "Serial prefix " + req.serialPrefix() + " is already used.");
        }
        Product p = new Product();
        apply(p, req);
        products.save(p);
        serials.createProductSequence(p.getId());
        audit.record(actor, "product", p.getId(), "created", Map.of("pn", p.getPn()));
        return ProductView.of(p);
    }

    public ProductView updateProduct(Long id, ProductRequest req, User actor) {
        Product p = product(id);
        if (!p.getPn().equals(req.pn()) && products.existsByPn(req.pn())) {
            throw ApiException.conflict("DUPLICATE", "Product " + req.pn() + " already exists.");
        }
        if (!p.getSerialPrefix().equals(req.serialPrefix())) {
            throw ApiException.conflict("PREFIX_LOCKED", "A product's serial prefix cannot change.");
        }
        apply(p, req);
        audit.record(actor, "product", p.getId(), "updated", Map.of("pn", p.getPn()));
        return ProductView.of(p);
    }

    private void apply(Product p, ProductRequest req) {
        p.setPn(req.pn());
        p.setName(req.name());
        p.setSerialPrefix(req.serialPrefix());
        if (req.revision() != null) p.setRevision(req.revision());
    }

    @Transactional(readOnly = true)
    public Product product(Long id) {
        return Nulls.find(products, id, () -> ApiException.notFound("PRODUCT_NOT_FOUND", "Product " + id + " not found."));
    }
}
