package com.traveler.mes.unit;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.datamatrix.DataMatrixWriter;
import com.google.zxing.datamatrix.encoder.SymbolShapeHint;
import com.traveler.mes.reference.Product;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.IsoFields;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Unit label: the DataMatrix encodes only the serial (everything else is looked up from it); product,
 * revision and a YYWW date code (work-order release week) are printed beside it for people.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UnitLabelService {
    static final int MODULE = 4;   // px per DataMatrix module
    static final int QUIET = 2;    // quiet zone, in modules

    private final UnitService units;

    public String svg(String serial) {
        Unit unit = units.bySerial(serial);
        Product product = unit.getWorkOrder().getProduct();
        BitMatrix m = new DataMatrixWriter().encode(unit.getSerial(), BarcodeFormat.DATA_MATRIX, 0, 0,
                Map.of(EncodeHintType.DATA_MATRIX_SHAPE, SymbolShapeHint.FORCE_SQUARE));

        int code = (m.getWidth() + 2 * QUIET) * MODULE;
        int width = code + 220;
        int height = Math.max(code, 80);
        StringBuilder svg = new StringBuilder(4096);
        svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(width).append("\" height=\"")
                .append(height).append("\" viewBox=\"0 0 ").append(width).append(' ').append(height)
                .append("\" shape-rendering=\"crispEdges\">");
        svg.append("<rect width=\"100%\" height=\"100%\" fill=\"#fff\"/><path fill=\"#000\" d=\"");
        for (int y = 0; y < m.getHeight(); y++) {
            for (int x = 0; x < m.getWidth(); x++) {
                if (m.get(x, y)) {
                    svg.append('M').append((x + QUIET) * MODULE).append(' ').append((y + QUIET) * MODULE)
                            .append('h').append(MODULE).append('v').append(MODULE).append("h-").append(MODULE).append('z');
                }
            }
        }
        svg.append("\"/>");
        int tx = code + 8;
        text(svg, tx, 24, 18, true, unit.getSerial());
        text(svg, tx, 46, 13, false, product.getPn() + " Rev " + product.getRevision());
        String dateCode = dateCode(unit.getWorkOrder().getReleasedAt());
        if (dateCode != null) text(svg, tx, 66, 13, false, "DC " + dateCode);
        return svg.append("</svg>").toString();
    }

    /** YYWW, ISO week, UTC. */
    static String dateCode(Instant at) {
        if (at == null) return null;
        var d = at.atZone(ZoneOffset.UTC).toLocalDate();
        return String.format("%02d%02d", d.get(IsoFields.WEEK_BASED_YEAR) % 100, d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
    }

    private static void text(StringBuilder svg, int x, int y, int size, boolean bold, String s) {
        svg.append("<text x=\"").append(x).append("\" y=\"").append(y).append("\" font-family=\"monospace\" font-size=\"")
                .append(size).append('"').append(bold ? " font-weight=\"bold\"" : "").append('>')
                .append(escape(s)).append("</text>");
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
