package ch.hslu.blebooking.backend.invoice.internal;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import net.codecrete.qrbill.canvas.PDFCanvas;
import net.codecrete.qrbill.generator.Address;
import net.codecrete.qrbill.generator.Bill;
import net.codecrete.qrbill.generator.BillFormat;
import net.codecrete.qrbill.generator.GraphicsFormat;
import net.codecrete.qrbill.generator.Language;
import net.codecrete.qrbill.generator.OutputSize;
import net.codecrete.qrbill.generator.QRBill;

@Component
class InvoicePdfGenerator {
	private static final ZoneId SWISS_ZONE = ZoneId.of("Europe/Zurich");
	private static final DateTimeFormatter SWISS_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy").withZone(SWISS_ZONE);
	private static final DateTimeFormatter SWISS_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
			.withZone(SWISS_ZONE);
	private static final PDColor BLACK = color(17, 17, 17);
	private static final PDColor GRAY = color(107, 114, 128);
	private static final PDColor LINE = color(209, 213, 219);
	private static final PDColor TABLE_HEADER = color(243, 244, 246);
	private static final float MM = 72f / 25.4f;
	private static final float PAGE_HEIGHT_MM = 297f;

	@Value("${APP_INVOICE_CREDITOR_NAME:Hochschule Luzern - Informatik}")
	private String creditorName;
	@Value("${APP_INVOICE_CREDITOR_SITE:Campus Zug-Rotkreuz}")
	private String creditorSite;
	@Value("${APP_INVOICE_CREDITOR_STREET:Suurstoffi}")
	private String creditorStreet;
	@Value("${APP_INVOICE_CREDITOR_HOUSE_NO:1}")
	private String creditorHouseNo;
	@Value("${APP_INVOICE_CREDITOR_POSTAL_CODE:6343}")
	private String creditorPostalCode;
	@Value("${APP_INVOICE_CREDITOR_TOWN:Risch-Rotkreuz}")
	private String creditorTown;
	@Value("${APP_INVOICE_CREDITOR_COUNTRY:CH}")
	private String creditorCountry;
	@Value("${APP_INVOICE_CREDITOR_IBAN:CH9300762011623852957}")
	private String creditorIban;

	byte[] generate(Invoice invoice, String customer, String email, String resource, Instant bookedStart,
			Instant bookedEnd, Instant actualStart, Instant actualEnd, boolean noShow,
			InvoicePricing.Breakdown breakdown) {
		try {
			byte[] basePdf = invoicePage(invoice, customer, email, resource, bookedStart, bookedEnd, actualStart,
					actualEnd, noShow, breakdown);
			try (PDDocument document = Loader.loadPDF(basePdf); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
				Bill bill = createBill(invoice);
				try (PDFCanvas canvas = new PDFCanvas(document, 0)) {
					QRBill.draw(bill, canvas);
				}
				document.save(output);
				return output.toByteArray();
			}
		} catch (IOException e) {
			throw new IllegalStateException("Could not generate invoice PDF", e);
		}
	}

	private byte[] invoicePage(Invoice invoice, String customer, String email, String resource, Instant bookedStart,
			Instant bookedEnd, Instant actualStart, Instant actualEnd, boolean noShow,
			InvoicePricing.Breakdown breakdown) throws IOException {
		try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			PDPage page = new PDPage(PDRectangle.A4);
			document.addPage(page);
			try (InputStream regularStream = getClass().getResourceAsStream("/fonts/DejaVuSans.ttf");
					InputStream boldStream = getClass().getResourceAsStream("/fonts/DejaVuSans-Bold.ttf")) {
				if (regularStream == null || boldStream == null) {
					throw new IOException("Missing embedded DejaVu Sans fonts");
				}
				PDFont regular = PDType0Font.load(document, regularStream);
				PDFont bold = PDType0Font.load(document, boldStream);
				try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
					drawHeader(document, stream, regular, bold);
					drawCustomer(stream, regular, bold, customer, email);
					drawTitle(stream, bold);
					drawInvoiceDetails(stream, regular, bold, invoice, resource);
					drawBookingTimes(stream, regular, bookedStart, bookedEnd, actualStart, actualEnd, noShow);
					drawPositions(stream, regular, bold, breakdown);
					drawFooter(stream, regular);
				}
			}
			document.save(output);
			return output.toByteArray();
		}
	}

	private void drawHeader(PDDocument document, PDPageContentStream stream, PDFont regular, PDFont bold)
			throws IOException {
		byte[] logoBytes;
		try (InputStream logoStream = getClass().getResourceAsStream("/invoice/hslu-logo.png")) {
			if (logoStream == null) {
				throw new IOException("Missing HSLU logo");
			}
			logoBytes = logoStream.readAllBytes();
		}
		PDImageXObject logo = PDImageXObject.createFromByteArray(document, logoBytes, "hslu-logo");
		float width = mm(59);
		float height = width * logo.getHeight() / logo.getWidth();
		stream.drawImage(logo, mm(25), topY(21) - height, width, height);
		rightText(stream, bold, 11, 185, 23.5f, "BLE Booking System", BLACK);
		rightText(stream, regular, 8, 185, 28, "Prototyp", GRAY);

		text(stream, regular, 8, 25, 44, creditorName, GRAY);
		if (creditorSite != null && !creditorSite.isBlank()) {
			text(stream, regular, 8, 25, 48, creditorSite, GRAY);
		}
		text(stream, regular, 8, 25, 52, creditorStreet + " " + creditorHouseNo, GRAY);
		text(stream, regular, 8, 25, 56, creditorPostalCode + " " + creditorTown, GRAY);
	}

	private void drawCustomer(PDPageContentStream stream, PDFont regular, PDFont bold, String customer, String email)
			throws IOException {
		text(stream, regular, 10, 118, 50, customer, BLACK);
		text(stream, regular, 9, 118, 55, email, GRAY);
	}

	private void drawTitle(PDPageContentStream stream, PDFont bold) throws IOException {
		text(stream, bold, 20, 25, 85, "Rechnung", BLACK);
		stream.setStrokingColor(BLACK);
		stream.setLineWidth(1.2f);
		stream.moveTo(mm(25), topY(88));
		stream.lineTo(mm(45), topY(88));
		stream.stroke();
	}

	private void drawInvoiceDetails(PDPageContentStream stream, PDFont regular, PDFont bold, Invoice invoice,
			String resource) throws IOException {
		LocalDate invoiceDate = invoice.getDueDate().minusDays(30);
		String[][] rows = {
				{"Rechnungsnummer", invoice.getInvoiceNumber()},
				{"Rechnungsdatum", SWISS_DATE.format(invoiceDate.atStartOfDay(SWISS_ZONE))},
				{"Fällig am", SWISS_DATE.format(invoice.getDueDate().atStartOfDay(SWISS_ZONE))},
				{"Buchung", "#" + invoice.getBookingId() + " · " + resource}
		};
		float y = 97;
		for (String[] row : rows) {
			text(stream, regular, 9, 25, y, row[0], GRAY);
			text(stream, regular, 9, 60, y, row[1], BLACK);
			y += 5.5f;
		}
	}

	private void drawBookingTimes(PDPageContentStream stream, PDFont regular, Instant bookedStart, Instant bookedEnd,
			Instant actualStart, Instant actualEnd, boolean noShow) throws IOException {
		String booked = "Gebucht " + SWISS_TIME.format(bookedStart) + "-" + timeOnly(bookedEnd);
		String effective = noShow ? "Kein Check-in" : "Effektiv " + SWISS_TIME.format(actualStart) + "-" + timeOnly(actualEnd);
		text(stream, regular, 8.5f, 25, 122, booked + "  ·  " + effective, GRAY);
	}

	private void drawPositions(PDPageContentStream stream, PDFont regular, PDFont bold,
			InvoicePricing.Breakdown breakdown) throws IOException {
		float left = mm(25);
		float right = mm(185);
		float headerTop = topY(132);
		float headerHeight = mm(7);
		stream.setNonStrokingColor(TABLE_HEADER);
		stream.addRect(left, headerTop - headerHeight, right - left, headerHeight);
		stream.fill();
		text(stream, bold, 8.5f, 27, 136.7f, "Beschreibung", BLACK);
		text(stream, bold, 8.5f, 110, 136.7f, "Menge", BLACK);
		text(stream, bold, 8.5f, 137, 136.7f, "Ansatz", BLACK);
		rightText(stream, bold, 8.5f, 183, 136.7f, "Betrag CHF", BLACK);

		float y = 144;
		for (InvoicePricing.Position position : breakdown.positions()) {
			String quantity = position.quantityMinutes() == null ? "" : position.quantityMinutes() + " Min.";
			String rate = position.rate() == null ? "" : money(position.rate()) + " / h";
			text(stream, regular, 9.5f, 27, y, position.label(), BLACK);
			text(stream, regular, 9.5f, 110, y, quantity, BLACK);
			text(stream, regular, 9.5f, 137, y, rate, BLACK);
			rightText(stream, regular, 9.5f, 183, y, amount(position.amount()), BLACK);
			line(stream, 25, 185, y + 2.3f, LINE, 0.35f);
			y += 8;
		}
		float totalLineY = y + 2;
		line(stream, 137, 185, totalLineY, BLACK, 0.8f);
		text(stream, bold, 11, 137, totalLineY + 5, "Total CHF", BLACK);
		rightText(stream, bold, 11, 183, totalLineY + 5, amount(breakdown.total()), BLACK);
	}

	private void drawFooter(PDPageContentStream stream, PDFont regular) throws IOException {
		text(stream, regular, 8.5f, 25, 178, "Zahlbar innert 30 Tagen mit dem QR-Zahlteil unten.", GRAY);
	}

	private Bill createBill(Invoice invoice) {
		Bill bill = new Bill();
		bill.setAccount(creditorIban);
		bill.setAmount(invoice.getFinalPrice());
		bill.setCurrency("CHF");
		Address address = new Address();
		address.setName(creditorName);
		address.setStreet(creditorStreet);
		address.setHouseNo(creditorHouseNo);
		address.setPostalCode(creditorPostalCode);
		address.setTown(creditorTown);
		address.setCountryCode(creditorCountry);
		bill.setCreditor(address);
		bill.setReference(invoice.getQrReference());
		bill.setUnstructuredMessage(invoice.getInvoiceNumber());
		BillFormat format = new BillFormat();
		format.setGraphicsFormat(GraphicsFormat.PDF);
		format.setOutputSize(OutputSize.QR_BILL_ONLY);
		format.setLanguage(Language.DE);
		bill.setFormat(format);
		return bill;
	}

	private void text(PDPageContentStream stream, PDFont font, float size, float xMm, float yMm, String value,
			PDColor color) throws IOException {
		stream.beginText();
		stream.setNonStrokingColor(color);
		stream.setFont(font, size);
		stream.newLineAtOffset(mm(xMm), topY(yMm));
		stream.showText(value == null ? "" : value);
		stream.endText();
	}

	private void rightText(PDPageContentStream stream, PDFont font, float size, float rightMm, float yMm, String value,
			PDColor color) throws IOException {
		float width = font.getStringWidth(value) * size / 1000;
		text(stream, font, size, rightMm - width / MM, yMm, value, color);
	}

	private void line(PDPageContentStream stream, float x1, float x2, float y, PDColor color, float width)
			throws IOException {
		stream.setStrokingColor(color);
		stream.setLineWidth(width);
		stream.moveTo(mm(x1), topY(y));
		stream.lineTo(mm(x2), topY(y));
		stream.stroke();
	}

	private static PDColor color(int red, int green, int blue) {
		return new PDColor(new float[] {red / 255f, green / 255f, blue / 255f}, PDDeviceRGB.INSTANCE);
	}

	private static float mm(float value) {
		return value * MM;
	}

	private static float topY(float yMm) {
		return mm(PAGE_HEIGHT_MM - yMm);
	}

	private static String timeOnly(Instant instant) {
		return DateTimeFormatter.ofPattern("HH:mm").withZone(SWISS_ZONE).format(instant);
	}

	private static String money(BigDecimal amount) {
		return "CHF " + amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
	}

	private static String amount(BigDecimal amount) {
		return amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
	}
}
