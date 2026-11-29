import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.TextAttribute;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.concurrent.ExecutorService;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/**
 * Universal Crime's live guide supplies airtimes. episodes.json supplies
 * episode details.
 */
class ColumboCountdown {
	private static final String GUIDE = "https://epg.pw/api/epg.json?lang=en&channel_id=492943&date=";
	private static final ZoneId CHICAGO = ZoneId.of("America/Chicago");
	private static final DateTimeFormatter AIRTIME = DateTimeFormatter.ofPattern("EEE, MMM d · h:mm a z", Locale.US)
			.withZone(CHICAGO);
	private static final DateTimeFormatter ORIGINAL_DATE = DateTimeFormatter.ofPattern("MMM d, uuuu", Locale.US);

	record Airing(Instant start, String program, String description) {
		boolean isColumbo() {
			return switch (program.strip().toLowerCase(Locale.ROOT)) {
				case "columbo", "prescription: murder", "ransom for a dead man" -> true;
				default -> false;
			};
		}
	}

	record Details(String title, String originalDate, String imageUrl, String pageUrl,
			String seasonNumber, String episodeNumber, String aiDescription) {
	}

	record Selection(Airing current, Airing next, Airing later) {
	}

	public static void main(String[] args) {
		SwingUtilities.invokeLater(() -> new Window().open());
	}

	private static String field(JsonObject object, String key) {
		JsonElement value = object.get(key);
		return value != null && value.isJsonPrimitive() ? value.getAsString().strip() : "";
	}

	static Map<String, Details> loadCatalog(Path path) throws IOException {
		Map<String, Details> catalog = new HashMap<>();
		try (Reader reader = Files.newBufferedReader(path)) {
			JsonElement root = JsonParser.parseReader(reader);
			if (!root.isJsonArray())
				throw new IOException("Expected an episode array");
			for (JsonElement entry : root.getAsJsonArray()) {
				if (!entry.isJsonObject())
					continue;
				JsonObject row = entry.getAsJsonObject();
				JsonElement epg = row.get("epg");
				if (epg == null || !epg.isJsonObject())
					continue;
				String description = field(epg.getAsJsonObject(), "desc");
				String title = field(row, "name");
				if (!description.isEmpty() && !title.isEmpty()) {
					JsonElement image = row.get("image");
					String url = "";
					if (image != null && image.isJsonObject()) {
						url = field(image.getAsJsonObject(), "medium");
						if (url.isEmpty())
							url = field(image.getAsJsonObject(), "original");
					}
					catalog.put(description, new Details(title, field(row, "airdate"), url, field(row, "url"),
							field(row, "seasonNumber"), field(row, "number"), field(row, "aiDescription")));
				}
			}
		}
		return Map.copyOf(catalog);
	}

	private static void fetchDay(HttpClient client, LocalDate date,
			TreeMap<Instant, Airing> schedule)
			throws IOException, InterruptedException {
		String dateParam = date.format(DateTimeFormatter.BASIC_ISO_DATE);
		HttpRequest request = HttpRequest.newBuilder(URI.create(GUIDE + dateParam))
				.timeout(Duration.ofSeconds(12)).GET().build();
		var response = client.send(request, HttpResponse.BodyHandlers.ofString());
		if (response.statusCode() != 200)
			throw new IOException("HTTP " + response.statusCode());
		JsonElement root = JsonParser.parseString(response.body());
		JsonElement rows = root.isJsonObject() ? root.getAsJsonObject().get("epg_list") : null;
		if (rows == null || !rows.isJsonArray())
			throw new IOException("Guide missing epg_list");

		for (JsonElement element : rows.getAsJsonArray()) {
			if (!element.isJsonObject())
				continue;
			JsonObject row = element.getAsJsonObject();
			try {
				Instant start = Instant.parse(field(row, "start_date"));
				schedule.put(start, new Airing(start, field(row, "title"), field(row, "desc")));
			} catch (DateTimeParseException ignored) {
				// A row without a usable timestamp cannot delimit an airing.
			}
		}
	}

	/**
	 * Input includes all programs sorted by start. The following slot ends the
	 * current slot.
	 */
	static Selection select(List<Airing> schedule, Instant now) {
		Airing lastStarted = null;
		Airing current = null;
		Airing next = null;
		Airing later = null;
		for (Airing slot : schedule) {
			if (!slot.start().isAfter(now)) {
				lastStarted = slot;
				continue;
			}
			if (lastStarted != null) {
				// Avoid bridging an entire missing UTC guide day.
				LocalDate followingDay = lastStarted.start().atZone(ZoneOffset.UTC).toLocalDate().plusDays(1);
				if (!slot.start().atZone(ZoneOffset.UTC).toLocalDate().isAfter(followingDay)) {
					current = lastStarted;
				}
				lastStarted = null;
			}
			if (slot.isColumbo()) {
				if (next == null) {
					next = slot;
				} else {
					later = slot;
					break;
				}
			}
		}
		return new Selection(current, next, later);
	}

	private static final Color BACKGROUND = new Color(0xE9DFD0);
	private static final Color INK = new Color(0x18212C);
	private static final Color SECONDARY = new Color(0x384757);
	private static final int STILL_WIDTH = 196;
	private static final int STILL_HEIGHT = 110;

	private static final String UI_FONT = chooseFont();

	private static String chooseFont() {
		var families = List.of(java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
				.getAvailableFontFamilyNames(Locale.ROOT));
		for (String name : List.of("Segoe UI", "Nimbus Sans", "Liberation Sans")) {
			if (families.contains(name))
				return name;
		}
		return Font.SANS_SERIF;
	}

	private static JLabel label(String text, int style, int size, Color color) {
		JLabel label = new JLabel(text);
		label.setFont(new Font(UI_FONT, style, size));
		label.setForeground(color);
		return label;
	}

	/** Fixed-size still; source photos are cropped to fill the same box. */
	private static final class FittedStill extends JComponent {
		private BufferedImage image;

		void setImage(BufferedImage image) {
			this.image = image;
			setVisible(image != null);
			revalidate();
			repaint();
		}

		@Override
		public Dimension getPreferredSize() {
			return new Dimension(STILL_WIDTH, STILL_HEIGHT);
		}

		@Override
		public Dimension getMinimumSize() {
			return getPreferredSize();
		}

		@Override
		public Dimension getMaximumSize() {
			return getPreferredSize();
		}

		@Override
		protected void paintComponent(Graphics g) {
			if (image == null || getWidth() <= 0 || getHeight() <= 0)
				return;
			int boxW = getWidth();
			int boxH = getHeight();
			double scale = Math.max(boxW / (double) image.getWidth(), boxH / (double) image.getHeight());
			int drawW = Math.max(1, (int) Math.round(image.getWidth() * scale));
			int drawH = Math.max(1, (int) Math.round(image.getHeight() * scale));
			int x = (boxW - drawW) / 2;
			int y = (boxH - drawH) / 2;
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
			g2.drawImage(image, x, y, drawW, drawH, null);
			g2.dispose();
		}
	}

	private static class EpisodePanel extends JPanel {
		private final JLabel headingLabel;
		private final JLabel title = label("Loading…", Font.BOLD, 22, INK);
		private final JLabel numbering = label("", Font.BOLD, 15, SECONDARY);
		private final JLabel metadata = label(" ", Font.PLAIN, 15, SECONDARY);
		private final JTextArea synopsis = new JTextArea(2, 36);
		private final JPanel text = new JPanel();
		private final FittedStill still = new FittedStill();
		private String requestedImage = "";
		private URI pageLink;

		EpisodePanel(String heading) {
			setBackground(new Color(0xF7F1E7));
			setLayout(new BorderLayout(16, 8));
			setBorder(BorderFactory.createEmptyBorder(14, 18, 14, 18));
			setAlignmentX(Component.LEFT_ALIGNMENT);
			headingLabel = label(heading, Font.BOLD, 17, new Color(0x235378));
			add(headingLabel, BorderLayout.NORTH);
			text.setOpaque(false);
			text.setLayout(new BoxLayout(text, BoxLayout.Y_AXIS));
			synopsis.setLineWrap(true);
			synopsis.setWrapStyleWord(true);
			synopsis.setEditable(false);
			synopsis.setOpaque(false);
			synopsis.setForeground(INK);
			synopsis.setFont(new Font(UI_FONT, Font.PLAIN, 17));
			synopsis.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
			for (var component : List.of(title, numbering, metadata, synopsis)) {
				component.setAlignmentX(LEFT_ALIGNMENT);
				text.add(component);
			}
			title.addMouseListener(new MouseAdapter() {
				@Override
				public void mouseClicked(MouseEvent event) {
					if (pageLink == null || !Desktop.isDesktopSupported())
						return;
					try {
						Desktop.getDesktop().browse(pageLink);
					} catch (IOException ignored) {
						// Opening the browser is optional.
					}
				}
			});
			add(text, BorderLayout.CENTER);
			still.setVisible(false);
			JPanel stillHolder = new JPanel(new BorderLayout());
			stillHolder.setOpaque(false);
			stillHolder.add(still, BorderLayout.NORTH);
			add(stillHolder, BorderLayout.WEST);
		}

		@Override
		public Dimension getMaximumSize() {
			return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
		}

		void display(Airing slot, Details details, String fallback, String heading) {
			headingLabel.setText(heading);
			boolean numbered = details != null && !details.seasonNumber().isBlank()
					&& !details.episodeNumber().isBlank();
			numbering.setVisible(numbered);
			numbering.setText(
					numbered ? "Season " + details.seasonNumber() + " · Episode " + details.episodeNumber() : "");
			if (slot == null) {
				title.setText(fallback);
				setPageLink("");
				metadata.setText("");
				synopsis.setText("");
				return;
			}
			title.setText(details != null ? details.title()
					: slot.program().isBlank() ? "Unidentified program" : slot.program());
			setPageLink(details != null ? details.pageUrl() : "");
			String original = "";
			if (details != null && !details.originalDate().isBlank()) {
				original = details.originalDate();
				try {
					original = LocalDate.parse(original).format(ORIGINAL_DATE);
				} catch (DateTimeParseException ignored) {
					// Preserve manually entered dates.
				}
				original = "Originally aired " + original;
			}
			metadata.setText(original);
			synopsis.setText(details != null && !details.aiDescription().isBlank()
					? details.aiDescription()
					: slot.description());
			// Measure wrapped text before pack(), including when a longer episode replaces
			// it.
			int wrapWidth = synopsis.getPreferredSize().width;
			synopsis.setSize(wrapWidth, Short.MAX_VALUE);
			synopsis.setCaretPosition(0);
		}

		void setStill(BufferedImage image) {
			still.setImage(image);
		}

		private void setPageLink(String url) {
			URI link = null;
			if (url != null && !url.isBlank()) {
				try {
					URI parsed = URI.create(url.strip());
					if ("https".equalsIgnoreCase(parsed.getScheme()))
						link = parsed;
				} catch (IllegalArgumentException ignored) {
					// Catalog URLs that are not absolute https are ignored.
				}
			}
			pageLink = link;
			title.setForeground(link == null ? INK : new Color(0x235378));
			title.setCursor(Cursor.getPredefinedCursor(
					link == null ? Cursor.DEFAULT_CURSOR : Cursor.HAND_CURSOR));
			var attributes = new HashMap<TextAttribute, Object>(title.getFont().getAttributes());
			if (link == null)
				attributes.remove(TextAttribute.UNDERLINE);
			else
				attributes.put(TextAttribute.UNDERLINE, TextAttribute.UNDERLINE_ON);
			title.setFont(title.getFont().deriveFont(attributes));
		}
	}

	private static class Window {
		private final JFrame frame = new JFrame("Columbo Countdown");
		private final JLabel countdown = label("Checking the guide…", Font.BOLD, 23, INK);
		private final JLabel status = label("Contacting Universal Crime…", Font.PLAIN, 15, SECONDARY);
		private final EpisodePanel onNow = new EpisodePanel("On now");
		private final EpisodePanel upNext = new EpisodePanel("Up next");
		private final EpisodePanel laterOn = new EpisodePanel("Then");
		private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
		private final ExecutorService images = Executors.newFixedThreadPool(2);
		private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
		private final Map<String, BufferedImage> imageCache = new HashMap<>();
		private BufferedImage fallbackPhoto;
		private final Timer timer = new Timer(1000, event -> render());
		private Map<String, Details> catalog = Map.of();
		private List<Airing> schedule = List.of();
		private Selection displayed;
		private boolean loaded;

		void open() {
			JPanel content = new JPanel(new BorderLayout(0, 12));
			content.setBackground(BACKGROUND);
			content.setBorder(BorderFactory.createEmptyBorder(18, 20, 16, 20));
			JPanel header = new JPanel(new BorderLayout(0, 4));
			header.setOpaque(false);
			header.add(countdown, BorderLayout.NORTH);
			JLabel why = label(
					"<html>Know when the next Columbo starts so you aren't dropped mid-episode, or waiting for one you've already seen.</html>",
					Font.PLAIN, 15, SECONDARY);
			header.add(why, BorderLayout.SOUTH);
			content.add(header, BorderLayout.NORTH);
			try {
				Path photo = Path.of("2Columbo.jpg");
				if (Files.isRegularFile(photo)) {
					BufferedImage image = ImageIO.read(photo.toFile());
					if (image != null)
						fallbackPhoto = image;
				}
			} catch (IOException ignored) {
				// A local portrait is optional.
			}
			JPanel episodes = new JPanel();
			episodes.setOpaque(false);
			episodes.setLayout(new BoxLayout(episodes, BoxLayout.Y_AXIS));
			episodes.add(onNow);
			episodes.add(Box.createVerticalStrut(10));
			episodes.add(upNext);
			episodes.add(Box.createVerticalStrut(10));
			episodes.add(laterOn);
			content.add(episodes, BorderLayout.CENTER);
			JLabel site = label("k-zimny.github.io/columbo-clock", Font.PLAIN, 14, new Color(0x235378));
			site.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			site.addMouseListener(new MouseAdapter() {
				@Override
				public void mouseClicked(MouseEvent event) {
					if (!Desktop.isDesktopSupported())
						return;
					try {
						Desktop.getDesktop().browse(URI.create("https://k-zimny.github.io/columbo-clock/"));
					} catch (IOException ignored) {
						// Opening the browser is optional.
					}
				}
			});
			JPanel footer = new JPanel(new BorderLayout(0, 2));
			footer.setOpaque(false);
			footer.add(status, BorderLayout.NORTH);
			footer.add(site, BorderLayout.SOUTH);
			content.add(footer, BorderLayout.SOUTH);
			frame.setContentPane(content);
			frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
			frame.addWindowListener(new WindowAdapter() {
				@Override
				public void windowClosed(WindowEvent event) {
					timer.stop();
					worker.shutdownNow();
					images.shutdownNow();
					client.shutdownNow();
				}
			});
			frame.pack();
			frame.setMinimumSize(new Dimension(frame.getWidth(), frame.getHeight()));
			frame.setLocationByPlatform(true);
			frame.setVisible(true);
			timer.start();
			worker.scheduleWithFixedDelay(this::refresh, 0, 15, TimeUnit.MINUTES);
		}

		private void refresh() {
			LocalDate today = LocalDate.now(ZoneOffset.UTC);
			TreeMap<Instant, Airing> fresh = new TreeMap<>();
			String issue = "";
			for (LocalDate date : List.of(today.minusDays(1), today, today.plusDays(1), today.plusDays(2))) {
				try {
					fetchDay(client, date, fresh);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return;
				} catch (IOException | JsonParseException e) {
					issue = "Some guide data is unavailable.";
					System.err.println("Guide for " + date + ": " + e.getMessage());
				}
			}
			Map<String, Details> local;
			try {
				local = loadCatalog(Path.of("episodes.json"));
			} catch (IOException | JsonParseException e) {
				local = Map.of();
				issue += " Local episode catalog unavailable.";
				System.err.println("Episode catalog: " + e.getMessage());
			}
			List<Airing> updated = List.copyOf(fresh.values());
			Map<String, Details> details = local;
			String note = issue.strip();
			SwingUtilities.invokeLater(() -> {
				if (!frame.isDisplayable())
					return;
				if (!updated.isEmpty())
					schedule = updated;
				catalog = details;
				loaded = true;
				displayed = null;
				String message = note.isEmpty() ? "Guide refreshes every 15 minutes." : note;
				if (updated.isEmpty() && !schedule.isEmpty())
					message = "Showing the last available guide.";
				status.setText("Universal Crime   ·   Chicago time   ·   " + message);
				render();
			});
		}

		private static String cardHeading(String label, Airing slot, boolean includeTime) {
			if (slot != null && includeTime)
				return label + "  ·  " + AIRTIME.format(slot.start());
			return label;
		}

		private void updateCard(EpisodePanel panel, Airing slot, String emptyText, String heading) {
			boolean columbo = slot != null && slot.isColumbo();
			Details details = columbo ? catalog.get(slot.description()) : null;
			panel.display(slot, details, emptyText, heading);
			String url = details == null ? "" : details.imageUrl();
			String previous = panel.requestedImage;
			panel.requestedImage = url;
			BufferedImage cached = imageCache.get(url);
			panel.setStill(cached != null ? cached : columbo ? fallbackPhoto : null);
			if (url.isBlank() || cached != null || url.equals(previous))
				return;

			images.submit(() -> {
				BufferedImage downloaded = null;
				try {
					URI uri = URI.create(url);
					if ("https".equalsIgnoreCase(uri.getScheme())) {
						var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(12)).GET().build();
						var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
						if (response.statusCode() == 200)
							downloaded = ImageIO.read(new ByteArrayInputStream(response.body()));
					}
				} catch (IOException | IllegalArgumentException e) {
					System.err.println("Episode image: " + e.getMessage());
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return;
				}
				BufferedImage result = downloaded;
				SwingUtilities.invokeLater(() -> {
					if (!frame.isDisplayable())
						return;
					if (result != null)
						imageCache.put(url, result);
					if (!url.equals(panel.requestedImage))
						return;
					if (result == null) {
						panel.requestedImage = ""; // Retry on the next guide refresh.
					} else {
						panel.setStill(result);
						frame.pack();
					}
				});
			});
		}

		private void render() {
			if (!loaded)
				return;
			Instant now = Instant.now();
			Selection selection = select(schedule, now);
			if (!Objects.equals(displayed, selection)) {
				updateCard(onNow, selection.current(), "Current airing unconfirmed",
						cardHeading("On now", selection.current(), false));
				updateCard(upNext, selection.next(), "No upcoming episode listed",
						cardHeading("Up next", selection.next(), true));
				updateCard(laterOn, selection.later(), "Nothing else listed yet",
						cardHeading("Then", selection.later(), true));
				displayed = selection;
				frame.pack();
			}
			if (selection.next() == null) {
				countdown.setText("Columbo Countdown");
			} else {
				long seconds = selection.next().start().getEpochSecond() - now.getEpochSecond();
				countdown.setText("Next Columbo starts in: %d:%02d:%02d".formatted(
						seconds / 3600, seconds / 60 % 60, seconds % 60));
			}
		}
	}
}
