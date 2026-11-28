package vn.petclinic.billing;

import com.lowagie.text.Document;
import com.lowagie.text.Font;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import java.io.ByteArrayOutputStream;
import java.text.NumberFormat;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
class InvoicePdf {
    byte[] render(BillingController.InvoiceView invoice, byte[] qr) throws Exception {
        byte[] fontBytes;
        try (var stream = new ClassPathResource("fonts/NotoSans-Regular.ttf").getInputStream()) {
            fontBytes = stream.readAllBytes();
        }
        var embedded = BaseFont.createFont("NotoSans-Regular.ttf", BaseFont.IDENTITY_H, BaseFont.EMBEDDED,
                true, fontBytes, null);
        var text = new Font(embedded, 10);
        var title = new Font(embedded, 19, Font.BOLD);
        var vnd = NumberFormat.getIntegerInstance(Locale.forLanguageTag("vi-VN"));
        var out = new ByteArrayOutputStream();
        var document = new Document();
        PdfWriter.getInstance(document, out);
        document.open();
        try {
            document.add(new Paragraph("HÓA ĐƠN PHÒNG KHÁM THÚ Y", title));
            document.add(new Paragraph("Mã hóa đơn: " + invoice.id() + "  |  Lượt khám: " + invoice.visitId(), text));
            document.add(new Paragraph("Chủ nuôi: " + invoice.ownerName() + "  |  Thú cưng: " + invoice.petName(), text));
            String branchName = invoice.branchName() == null ? "Phòng khám chính" : invoice.branchName();
            String location = invoice.branchAddress() == null ? branchName : branchName + " · " + invoice.branchAddress();
            document.add(new Paragraph("Cơ sở khám: " + location, text));
            var date = invoice.createdAt().atOffset(ZoneOffset.ofHours(7))
                    .format(DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm"));
            document.add(new Paragraph("Ngày lập: " + date, text));

            var table = new PdfPTable(new float[]{4, 1, 2, 2});
            table.setWidthPercentage(100);
            table.setSpacingBefore(16);
            for (String heading : new String[]{"Dịch vụ", "SL", "Đơn giá", "Thành tiền"}) {
                table.addCell(new Phrase(heading, text));
            }
            table.setHeaderRows(1);
            for (var line : invoice.items()) {
                table.addCell(new Phrase(line.name(), text));
                table.addCell(new Phrase(String.valueOf(line.quantity()), text));
                table.addCell(new Phrase(vnd.format(line.unitPrice()), text));
                table.addCell(new Phrase(vnd.format(line.lineTotal()), text));
            }
            document.add(table);
            document.add(new Paragraph("Tổng tiền: " + vnd.format(invoice.total()) + " VND", text));
            document.add(new Paragraph(invoice.paid() ? "Đã thanh toán" : "Chưa thanh toán", text));
            if (qr != null) {
                var image = com.lowagie.text.Image.getInstance(qr);
                image.scaleToFit(145, 145);
                image.setSpacingBefore(10);
                document.add(image);
                document.add(new Paragraph("Nội dung chuyển khoản: PETCLINIC " + invoice.id(), text));
            }
        } finally {
            document.close();
        }
        return out.toByteArray();
    }
}
