package chatapp.admin.ui;

import chatapp.admin.network.AdminClient;
import chatapp.admin.network.AdminClient.Authenticator;
import chatapp.admin.ui.accounts.Accounts;
import chatapp.admin.ui.accounts.Prompts;
import chatapp.admin.ui.groups.Groups;
import chatapp.admin.ui.history.History;
import chatapp.admin.ui.analytics.Analytics;
import chatapp.admin.ui.login.AdminLogin;
import chatapp.admin.ui.moderation.Moderation;
import chatapp.admin.ui.preview.PreviewAdminService;
import chatapp.admin.ui.preview.PreviewData;
import chatapp.admin.ui.shared.Background;
import chatapp.common.service.AdminService;
import chatapp.admin.ui.shared.PeriodPicker;
import chatapp.admin.ui.shared.Ui;
import chatapp.common.dto.admin.AdminProfile;
import javax.swing.*;
import java.awt.*;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

public final class AdminFrame extends JFrame {
    /** The reporting time zone of the project; "today" and the default year follow it. */
    private static final ZoneId REPORTING_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private final CardLayout cards = new CardLayout();
    private final JPanel root = new JPanel(cards);
    private final AdminLogin login;
    private final AdminClient client;
    private JPanel workspace;
    private boolean signedIn;

    public AdminFrame() {
        this(AdminClient.fromConfig());
    }

    public AdminFrame(AdminClient client) {
        super("ChatApp Admin");
        this.client = client;
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        Ui.install();
        login = new AdminLogin(client::signIn, this::showWorkspace);
        client.onConnectionLost(() -> SwingUtilities.invokeLater(this::connectionLost));
        root.add(login, "Login");
        setContentPane(root);
        setSize(1280, 800);
        setMinimumSize(new Dimension(1050, 660));
        setLocationRelativeTo(null);
    }

    /** Opens a fresh workspace, so preview edits from a previous session are discarded. */
    private void showWorkspace(AdminProfile profile) {
        if (workspace != null) root.remove(workspace);
        workspace = createContent(this::signOut, profile.fullName(), client.service(), Background.swing());
        root.add(workspace, "Workspace");
        signedIn = true;
        cards.show(root, "Workspace");
    }

    private void signOut() {
        signedIn = false;
        new SwingWorker<Void, Void>() { // the server call must not block the Swing thread
            @Override protected Void doInBackground() {
                client.signOut();
                return null;
            }
        }.execute();
        showLogin();
    }

    private void showLogin() {
        login.reset();
        cards.show(root, "Login");
    }

    /** The server ended the connection while an administrator was signed in. */
    private void connectionLost() {
        if (!signedIn) return; // a failed sign-in already shows its own message
        signedIn = false;
        showLogin();
        login.showMessage("The connection to the server was lost. Sign in again.");
    }

    /** The signed-in workspace without a sign-out target; used directly by tests. */
    public static JPanel createContent() {
        return createContent(() -> {}, PreviewData.ADMIN_NAME);
    }

    public static JPanel createContent(Runnable onSignOut) {
        return createContent(onSignOut, PreviewData.ADMIN_NAME);
    }

    public static JPanel createContent(Runnable onSignOut, String adminName) {
        Ui.install();
        PreviewData preview = new PreviewData();
        return new Workspace(onSignOut, adminName, preview, new PreviewAdminService(preview), Background.INLINE, PreviewData.NOW.toLocalDate());
    }

    /** A workspace whose Users pages talk to {@code service}; the other pages still show the preview data. */
    public static JPanel createContent(Runnable onSignOut, String adminName, AdminService service, Background background) {
        Ui.install();
        return new Workspace(onSignOut, adminName, new PreviewData(), service, background, LocalDate.now(REPORTING_ZONE));
    }

    public static AdminLogin createLogin(Authenticator authenticator, Consumer<AdminProfile> onSignedIn) {
        Ui.install();
        return new AdminLogin(authenticator, onSignedIn);
    }

    private static final class Workspace extends JPanel {
        private final PreviewData data;
        private final AdminService service;
        private final Background background;
        private final PeriodPicker period;
        private final LocalDate today;
        private final JPanel content = new JPanel(new CardLayout());
        private final Map<String, JButton> buttons = new LinkedHashMap<>();
        private final Runnable onSignOut;
        private final String adminName;
        private Component current;

        Workspace(Runnable onSignOut, String adminName, PreviewData data, AdminService service, Background background,
                  LocalDate today) {
            super(new BorderLayout());
            this.onSignOut = onSignOut;
            this.adminName = adminName;
            this.data = data;
            this.service = service;
            this.background = background;
            this.today = today;
            this.period = new PeriodPicker(today.getYear());
            add(sidebar(), BorderLayout.WEST);
            add(content, BorderLayout.CENTER);
            showPage("Users");
        }

        private JPanel sidebar() {
            JPanel side = Ui.column();
            side.setOpaque(true);
            side.setBackground(Ui.RAIL);
            side.setPreferredSize(new Dimension(224, 0));
            side.setBorder(BorderFactory.createEmptyBorder(16, 16, 15, 16));
            JLabel brand = Ui.label("ChatApp Admin", 17, true);
            brand.setForeground(Color.WHITE);
            JLabel mark = new JLabel(Ui.icon("brand", 22), SwingConstants.CENTER);
            mark.setOpaque(true);
            mark.setBackground(Ui.BLUE);
            mark.setPreferredSize(new Dimension(34, 34));
            JPanel brandRow = Ui.row();
            brandRow.add(mark);
            brandRow.add(brand);
            side.add(brandRow);
            side.add(Box.createVerticalStrut(27));
            section(side, "Manage Accounts");
            link(side, "Users", "users");
            section(side, "Monitor & Moderate");
            link(side, "Account History", "clock");
            link(side, "Chat Groups", "group");
            link(side, "Spam Reports", "flag");
            section(side, "Analyze Usage");
            link(side, "Analytics", "chart");
            side.add(Box.createVerticalGlue());
            JSeparator divider = new JSeparator();
            divider.setForeground(Ui.RAIL_ACTIVE);
            divider.setMaximumSize(new Dimension(192, 1));
            side.add(divider);
            JLabel admin = Ui.label("   " + adminName, 13, true);
            admin.setForeground(Color.WHITE);
            side.add(Box.createVerticalStrut(12));
            side.add(admin);
            side.add(Box.createVerticalStrut(6));
            JButton signOut = Ui.button("Sign Out", Ui.RAIL, Ui.RAIL_MUTED, () -> {
                if (JOptionPane.showConfirmDialog(this, "Sign out of ChatApp Admin?", "Sign Out",
                        JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) onSignOut.run();
            });
            signOut.setIcon(Ui.icon("exit", 17));
            signOut.setHorizontalAlignment(SwingConstants.LEFT);
            side.add(signOut);
            brandRow.setMaximumSize(new Dimension(192, brandRow.getPreferredSize().height));
            for (Component child : side.getComponents()) {
                if (child instanceof JComponent item) item.setAlignmentX(Component.LEFT_ALIGNMENT);
            }
            return side;
        }

        private void section(JPanel side, String text) {
            JLabel label = Ui.label("   " + text, 12, true);
            label.setForeground(Ui.RAIL_MUTED);
            side.add(Box.createVerticalStrut(12));
            side.add(label);
            side.add(Box.createVerticalStrut(4));
        }

        private void link(JPanel side, String name, String icon) {
            JButton button = new JButton(name) {
                @Override protected void paintComponent(Graphics graphics) {
                    Graphics2D g = (Graphics2D) graphics.create();
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setColor(isSelected() || getModel().isRollover() ? Ui.RAIL_ACTIVE : Ui.RAIL);
                    g.fillRoundRect(0, 0, getWidth(), getHeight(), 8, 8);
                    g.dispose();
                    super.paintComponent(graphics);
                }
            };
            button.putClientProperty("navIcon", icon);
            button.setContentAreaFilled(false);
            button.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
            button.setHorizontalAlignment(SwingConstants.LEFT);
            button.setIconTextGap(10);
            button.setPreferredSize(new Dimension(192, 39));
            button.setMaximumSize(new Dimension(192, 39));
            button.addActionListener(e -> showPage(name));
            buttons.put(name, button);
            side.add(button);
        }

        private void showPage(String name) {
            for (var entry : buttons.entrySet()) {
                JButton b = entry.getValue();
                boolean active = entry.getKey().equals(name);
                b.setSelected(active);
                b.setForeground(active ? Color.WHITE : Ui.RAIL_MUTED);
                b.setIcon(Ui.icon(b.getClientProperty("navIcon") + (active ? "-active" : ""), 18));
            }
            if (current != null) content.remove(current);
            current = switch (name) {
                case "Users" -> new Accounts(service, period, background, Prompts.SWING);
                case "Account History" -> new History(service, period, background, today);
                case "Chat Groups" -> new Groups(service, period, background);
                case "Analytics" -> new Analytics(data, period);
                default -> new Moderation(service, period, background, Prompts.SWING);
            };
            content.add(current, name);
            ((CardLayout) content.getLayout()).show(content, name);
            content.revalidate();
            content.repaint();
        }
    }
}
