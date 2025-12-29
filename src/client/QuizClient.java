package client;

import common.Question;
import common.QuizService;
import common.User;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class QuizClient extends JFrame {
    private QuizService service;
    private User currentUser;
    private CardLayout cardLayout;
    private JPanel mainPanel;
    private JLabel connectionStatusLbl; // New Field

    // Modern Premium UI Colors (Dark Mode Inspired)
    private final Color CLR_BG = new Color(18, 18, 24); // Deep Midnight
    private final Color CLR_CARD = new Color(30, 30, 40); // Card Background
    private final Color CLR_FG = new Color(240, 240, 245); // Off White Text
    private final Color CLR_SUBTEXT = new Color(160, 160, 170);
    private final Color CLR_ACCENT = new Color(108, 92, 231); // Vibrant Purple
    private final Color CLR_SUCCESS = new Color(0, 184, 148); // Emerald
    private final Color CLR_DANGER = new Color(255, 118, 117); // Coral

    public QuizClient() {
        setTitle("Distributed Quiz System");
        setSize(900, 700); // Slightly larger for Admin View
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLocationRelativeTo(null);

        // Setup UI
        cardLayout = new CardLayout();
        mainPanel = new JPanel(cardLayout);
        mainPanel.setBackground(CLR_BG);

        // GLOBAL STYLES
        UIManager.put("Label.foreground", CLR_FG);
        UIManager.put("Panel.background", CLR_BG);
        UIManager.put("TextField.background", new Color(45, 45, 60));
        UIManager.put("TextField.foreground", Color.WHITE);
        UIManager.put("TextField.caretColor", Color.WHITE);
        UIManager.put("PasswordField.background", new Color(45, 45, 60));
        UIManager.put("PasswordField.foreground", Color.WHITE);
        UIManager.put("OptionPane.background", CLR_BG);
        UIManager.put("OptionPane.messageForeground", CLR_FG);

        mainPanel.add(createLoginPanel(), "LOGIN");
        mainPanel.add(createLoadingPanel(), "LOADING");

        add(mainPanel);

        // Try to connect to RMI
        connectToServer();
    }

    private java.util.Properties config;
    private java.util.List<String> serverList = new java.util.ArrayList<>();

    private void connectToServer() {
        new Thread(() -> {
            loadConfig();

            // 1. Try Config First
            boolean connected = tryConnectToKnownServers();

            // 2. If valid config failed, or no config, ASK USER
            if (!connected) {
                // Connection failed for all config entries. Ask User.
                askUserForIP();
            } else {
                // Connected successfully
                updateTopology();
            }
        }).start();
    }

    private boolean tryConnectToKnownServers() {
        for (String serverAddr : serverList) {
            if (attemptConnection(serverAddr)) {
                return true;
            }
        }
        return false;
    }

    private boolean attemptConnection(String serverAddr) {
        try {
            String[] parts = serverAddr.split(":");
            if (parts.length < 2)
                return false;
            String host = parts[0];
            int port = Integer.parseInt(parts[1]);

            System.out.println("Trying to connect to " + host + ":" + port + "...");
            Registry registry = LocateRegistry.getRegistry(host, port);

            try {
                service = (QuizService) registry.lookup("QuizService");
                System.out.println("Connected to Leader/Node at " + serverAddr);
                return true;
            } catch (java.rmi.NotBoundException nbe) {
                System.out.println("Node found at " + serverAddr + " but it is a BACKUP node.");
                String[] boundNames = registry.list();
                for (String name : boundNames) {
                    if (name.startsWith("Node_")) {
                        common.ElectionService es = (common.ElectionService) registry.lookup(name);
                        int leaderId = es.getCurrentLeaderId();
                        if (leaderId != -1) {
                            java.util.List<String> topo = es.getClusterTopology();
                            if (topo != null && leaderId > 0 && leaderId <= topo.size()) {
                                String leaderAddr = topo.get(leaderId - 1);
                                if (!leaderAddr.equals(serverAddr)) {
                                    System.out.println("Redirecting to Leader at: " + leaderAddr);
                                    return attemptConnection(leaderAddr);
                                }
                            }
                        }
                    }
                }
            }
            return false;
        } catch (Exception e) {
            System.err.println("Failed to connect to " + serverAddr + ": " + e.getMessage());
        }
        return false;
    }

    private void updateTopology() {
        // Fetch latest cluster list from the server we just connected to
        new Thread(() -> {
            try {
                java.util.List<String> cluster = service.getClusterTopology();
                if (cluster != null && !cluster.isEmpty()) {
                    System.out.println("Received Cluster Topology: " + cluster);
                    // Update our list, avoiding duplicates but keeping order?
                    // Actually, replace list or merge? For robustness, let's merge.
                    for (String s : cluster) {
                        if (!serverList.contains(s)) {
                            serverList.add(s);
                        }
                    }
                    if (connectionStatusLbl != null) {
                        connectionStatusLbl.setText("Cluster Synced (" + cluster.size() + " nodes)");
                    }
                }
            } catch (Exception e) {
                System.err.println("Failed to update topology: " + e.getMessage());
            }
        }).start();
    }

    private void askUserForIP() {
        SwingUtilities.invokeLater(() -> {
            String input = JOptionPane.showInputDialog(this,
                    "Could not connect to default servers.\nPlease enter the Server IP:Port (e.g., 192.168.1.5:1099):",
                    "Connect to Server",
                    JOptionPane.QUESTION_MESSAGE);

            if (input != null && !input.trim().isEmpty()) {
                new Thread(() -> {
                    String cleanInput = input.trim();
                    if (attemptConnection(cleanInput)) {
                        serverList.add(0, cleanInput); // Add to front
                        System.out.println("Connected to manually entered server: " + cleanInput);
                        JOptionPane.showMessageDialog(this, "Connected successfully!");
                        updateTopology(); // SYNC NOW
                    } else {
                        JOptionPane.showMessageDialog(this, "Connection Failed.");
                        // Retry?
                        askUserForIP();
                    }
                }).start();
            } else {
                JOptionPane.showMessageDialog(this, "Exiting application as no server was selected.");
                System.exit(0);
            }
        });
    }

    private void loadConfig() {
        config = new java.util.Properties();

        // 1. Try config.properties first (Legacy/Default)
        try (java.io.InputStream input = new java.io.FileInputStream("config.properties")) {
            config.load(input);
            for (String key : config.stringPropertyNames()) {
                if (key.startsWith("node.")) {
                    String val = config.getProperty(key);
                    if (!serverList.contains(val))
                        serverList.add(val);
                }
            }
        } catch (Exception e) {
            System.err.println("Client: No config.properties found.");
        }

        // 2. Load peers.txt (The Authority)
        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader("peers.txt"))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#"))
                    continue;
                if (!serverList.contains(line)) {
                    serverList.add(line);
                }
            }
            System.out.println("Client loaded " + serverList.size() + " potential servers from peers.txt/config.");
        } catch (Exception e) {
            System.err.println("Client could not load peers.txt.");
        }
    }

    // ---------------- ROBUST RMI CONNECTION LOGIC ----------------
    private interface RemoteTask<T> {
        T execute() throws Exception;
    }

    private <T> T executeSafe(RemoteTask<T> task) {
        try {
            return task.execute();
        } catch (Exception e) {
            // Check if it's a logic error (App Exception) vs Network Error
            if (!isConnectionError(e)) {
                String msg = e.getMessage();
                // Clean up RMI wrapper noise
                if (msg != null) {
                    if (msg.contains("nested exception is:")) {
                        int index = msg.lastIndexOf("java.rmi.RemoteException:");
                        if (index != -1) {
                            msg = msg.substring(index + "java.rmi.RemoteException:".length()).trim();
                        }
                    }
                    if (msg.contains("Server Exception:")) {
                        msg = msg.replace("Server Exception:", "").trim();
                    }
                }
                final String showMsg = (msg == null || msg.isEmpty()) ? "Unknown Error" : msg;
                SwingUtilities.invokeLater(
                        () -> JOptionPane.showMessageDialog(this, showMsg, "Error", JOptionPane.ERROR_MESSAGE));
                return null;
            }

            System.err.println("RMI Call Failed: " + e.getMessage());
            // Try to reconnect with Failover (Limitless retry? Or One pass?)
            System.out.println("Attempting Failover Reconnect to " + serverList.size() + " nodes...");

            for (String serverAddr : serverList) {
                if (attemptConnection(serverAddr)) {
                    System.out.println("Reconnected to " + serverAddr);
                    try {
                        // Retry the original task
                        return task.execute();
                    } catch (Exception retryEx) {
                        System.err.println("Retry execution failed: " + retryEx.getMessage());
                        // If retry failed with network error, continue loop. Else return null.
                        if (!isConnectionError(retryEx))
                            return null;
                    }
                }
            }

            SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(this,
                    "Connection Lost to ALL Servers.\nLeader election might be in progress."));
            return null;
        }
    }

    private boolean isConnectionError(Exception e) {
        if (e instanceof java.rmi.ConnectException || e instanceof java.rmi.ConnectIOException
                || e instanceof java.rmi.UnknownHostException || e instanceof java.rmi.NoSuchObjectException) {
            return true;
        }
        String msg = e.getMessage();
        if (msg == null)
            return false;
        msg = msg.toLowerCase();
        return msg.contains("connection refused") || msg.contains("connection reset") || msg.contains("refused to host")
                || msg.contains("lookup");
    }
    // -----------------------------------------------------------

    private JPanel createLoadingPanel() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(CLR_BG);

        JLabel l = new JLabel("Loading...", SwingConstants.CENTER);
        l.setForeground(CLR_FG);
        l.setFont(new Font("Segoe UI", Font.BOLD, 18));
        p.add(l, BorderLayout.CENTER);

        // Add back button for students who might get stuck
        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.CENTER));
        buttonPanel.setBackground(CLR_BG);
        JButton backBtn = createStyledButton("← Back");
        backBtn.addActionListener(e -> {
            if (currentUser != null && "STUDENT".equalsIgnoreCase(currentUser.getRole())) {
                loadSubjectSelection();
            } else {
                cardLayout.show(mainPanel, "LOGIN");
            }
        });
        buttonPanel.add(backBtn);
        p.add(buttonPanel, BorderLayout.SOUTH);

        return p;
    }

    private JPanel createLoginPanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBackground(CLR_BG);

        // Card Panel for Login
        JPanel card = new JPanel(new GridBagLayout());
        card.setBackground(CLR_CARD);
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(60, 60, 80), 1),
                BorderFactory.createEmptyBorder(30, 40, 30, 40)));

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.insets = new Insets(10, 10, 10, 10);
        gbc.fill = GridBagConstraints.HORIZONTAL;

        JLabel title = new JLabel("Distributed Quiz System", SwingConstants.CENTER);
        title.setFont(new Font("Segoe UI", Font.BOLD, 26));
        title.setForeground(CLR_ACCENT);

        JLabel subtitle = new JLabel("Please enter your credentials to continue", SwingConstants.CENTER);
        subtitle.setFont(new Font("Segoe UI", Font.PLAIN, 12));
        subtitle.setForeground(CLR_SUBTEXT);

        JTextField userField = new JTextField(15);
        userField.setPreferredSize(new Dimension(250, 35));
        JPasswordField passField = new JPasswordField(15);
        passField.setPreferredSize(new Dimension(250, 35));

        JButton loginBtn = createStyledButton("SIGN IN");
        loginBtn.setBackground(CLR_ACCENT);

        loginBtn.addActionListener(e -> {
            String u = userField.getText().trim();
            String p = new String(passField.getPassword());
            if (u.isEmpty() || p.isEmpty()) {
                JOptionPane.showMessageDialog(this, "Username and Password are required.");
                return;
            }
            performLogin(u, p);
        });

        // Connection Status
        String currentServer = serverList.isEmpty() ? "Disconnected" : serverList.get(0);
        connectionStatusLbl = new JLabel("Node: " + currentServer, SwingConstants.CENTER);
        connectionStatusLbl.setFont(new Font("Segoe UI", Font.ITALIC, 11));
        connectionStatusLbl.setForeground(CLR_SUBTEXT);

        JButton changeServerBtn = new JButton("Change Host");
        changeServerBtn.setFont(new Font("Segoe UI", Font.PLAIN, 10));
        changeServerBtn.setBackground(CLR_CARD);
        changeServerBtn.setForeground(CLR_ACCENT);
        changeServerBtn.setBorder(null);
        changeServerBtn.setCursor(new Cursor(Cursor.HAND_CURSOR));
        changeServerBtn.addActionListener(e -> askUserForIP());

        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.gridwidth = 2;
        card.add(title, gbc);

        gbc.gridy = 1;
        card.add(subtitle, gbc);

        gbc.gridy = 2;
        gbc.insets = new Insets(20, 10, 5, 10);
        JLabel l1 = new JLabel("USERNAME");
        l1.setFont(new Font("Segoe UI", Font.BOLD, 10));
        l1.setForeground(CLR_SUBTEXT);
        card.add(l1, gbc);

        gbc.gridy = 3;
        gbc.insets = new Insets(0, 10, 10, 10);
        card.add(userField, gbc);

        gbc.gridy = 4;
        gbc.insets = new Insets(10, 10, 5, 10);
        JLabel l2 = new JLabel("PASSWORD");
        l2.setFont(new Font("Segoe UI", Font.BOLD, 10));
        l2.setForeground(CLR_SUBTEXT);
        card.add(l2, gbc);

        gbc.gridy = 5;
        gbc.insets = new Insets(0, 10, 20, 10);
        card.add(passField, gbc);

        gbc.gridy = 6;
        card.add(loginBtn, gbc);

        gbc.gridy = 7;
        gbc.insets = new Insets(20, 10, 0, 10);
        card.add(connectionStatusLbl, gbc);

        gbc.gridy = 8;
        gbc.insets = new Insets(5, 10, 0, 10);
        card.add(changeServerBtn, gbc);

        panel.add(card);
        return panel;
    }

    private void performLogin(String u, String p) {
        final String userU = u.trim();
        final String userP = p;

        new Thread(() -> {
            if (service == null) {
                SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(this,
                        "Not connected to any server.\nPlease checks your connection or 'Change Host'.",
                        "Connection Error", JOptionPane.ERROR_MESSAGE));
                return;
            }
            User user = executeSafe(() -> service.login(userU, userP));
            SwingUtilities.invokeLater(() -> {
                if (user != null) {
                    currentUser = user;
                    // Route based on role
                    if ("ADMIN".equalsIgnoreCase(user.getRole())) {
                        loadAdminDashboard();
                    } else if ("REVIEWER".equalsIgnoreCase(user.getRole())) {
                        loadReviewerDashboard();
                    } else if ("TEACHER".equalsIgnoreCase(user.getRole())) {
                        loadCreatorDashboard();
                    } else {
                        // Students always go to subject selection
                        // Per-exam submission check happens when they enter a course code
                        loadSubjectSelection();
                    }
                } else if (service != null) {
                    JOptionPane.showMessageDialog(this, "Invalid Credentials");
                }
            });
        }).start();
    }

    // ---------------- CREATOR DASHBOARD ----------------
    private void loadCreatorDashboard() {
        cardLayout.show(mainPanel, "LOADING");
        SwingUtilities.invokeLater(() -> {
            mainPanel.add(createCreatorPanel(), "CREATOR");
            cardLayout.show(mainPanel, "CREATOR");
        });
    }

    private JPanel createCreatorPanel() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(CLR_BG);

        // Header
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(CLR_CARD);
        header.setBorder(new EmptyBorder(15, 20, 15, 20));

        JLabel titleLbl = new JLabel("Exam Creator Dashboard");
        titleLbl.setFont(new Font("Segoe UI", Font.BOLD, 22));
        titleLbl.setForeground(CLR_ACCENT);

        JButton logoutBtn = new JButton("Logout");
        logoutBtn.setBackground(CLR_DANGER);
        logoutBtn.setForeground(Color.WHITE);
        logoutBtn.setFocusPainted(false);
        logoutBtn.addActionListener(e -> cardLayout.show(mainPanel, "LOGIN"));

        header.add(titleLbl, BorderLayout.WEST);
        header.add(logoutBtn, BorderLayout.EAST);

        // Create top container for header
        JPanel topContainer = new JPanel();
        topContainer.setLayout(new BoxLayout(topContainer, BoxLayout.Y_AXIS));
        topContainer.setBackground(CLR_BG);
        topContainer.add(header);

        // Toolbar
        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 15, 15));
        toolbar.setBackground(CLR_BG);

        JButton createSubjBtn = createStyledButton("+ NEW EXAM DRAFT");
        createSubjBtn.setBackground(CLR_SUCCESS);

        JButton addQueBtn = createStyledButton("+ ADD QUESTION");
        JButton refreshBtn = createStyledButton("REFRESH");

        createSubjBtn.addActionListener(e -> showCreateSubjectDialog());
        addQueBtn.addActionListener(e -> showAddQuestionDialog());

        toolbar.add(createSubjBtn);
        toolbar.add(addQueBtn);
        toolbar.add(refreshBtn);

        topContainer.add(toolbar);
        panel.add(topContainer, BorderLayout.NORTH);

        // Table showing creator's exams
        String[] columns = { "ID", "Exam Name", "Code", "Status", "Questions", "Next Step" };
        javax.swing.table.DefaultTableModel model = new javax.swing.table.DefaultTableModel(columns, 0) {
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable table = new JTable(model);
        table.setRowHeight(30);
        table.setFont(new Font("Segoe UI", Font.PLAIN, 14));
        table.setShowGrid(true);
        table.setGridColor(Color.LIGHT_GRAY);
        table.getTableHeader().setFont(new Font("Segoe UI", Font.BOLD, 14));
        table.getTableHeader().setBackground(CLR_CARD);
        table.getTableHeader().setForeground(CLR_ACCENT);

        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(new EmptyBorder(10, 10, 10, 10));
        panel.add(scroll, BorderLayout.CENTER);

        // Refresh logic
        java.awt.event.ActionListener refreshAction = e -> {
            new Thread(() -> {
                try {
                    List<common.Subject> exams = executeSafe(() -> service.getSubjectsByCreator(currentUser.getId()));
                    SwingUtilities.invokeLater(() -> {
                        model.setRowCount(0);
                        if (exams != null) {
                            for (common.Subject exam : exams) {
                                int qCount = executeSafe(() -> service.getQuestionCount(exam.getId()));
                                String nextStep = "";
                                switch (exam.getStatus()) {
                                    case "PENDING_REVIEW":
                                        nextStep = "Waiting for Reviewer approval";
                                        break;
                                    case "APPROVED_FOR_QUESTIONS":
                                        nextStep = "Add questions";
                                        break;
                                    case "QUESTIONS_PENDING":
                                        nextStep = "Waiting for Reviewer to publish";
                                        break;
                                    case "PUBLISHED":
                                        nextStep = "Live for students";
                                        break;
                                    default:
                                        nextStep = exam.getStatus();
                                }
                                model.addRow(new Object[] {
                                        exam.getId(),
                                        exam.getName(),
                                        exam.getAccessCode(),
                                        exam.getStatus(),
                                        qCount,
                                        nextStep
                                });
                            }
                        }
                    });
                } catch (Exception ex) {
                    ex.printStackTrace();
                }
            }).start();
        };

        refreshBtn.addActionListener(refreshAction);

        // Initial load
        refreshBtn.doClick();

        return panel;
    }

    private void showCreateSubjectDialog() {
        JTextField nameF = new JTextField();
        JTextField codeF = new JTextField();
        JTextField durationF = new JTextField("60"); // Default 1 hour

        Object[] msg = {
                "Exam Name:", nameF,
                "Access Code:", codeF,
                "Duration (Minutes, min 60):", durationF
        };

        int res = JOptionPane.showConfirmDialog(this, msg, "Create New Exam Draft", JOptionPane.OK_CANCEL_OPTION);
        if (res == JOptionPane.OK_OPTION) {
            String name = nameF.getText().trim();
            String code = codeF.getText().trim();
            String durStr = durationF.getText().trim();

            if (name.isEmpty() || code.isEmpty() || durStr.isEmpty()) {
                JOptionPane.showMessageDialog(this, "All fields are required.");
                return;
            }

            try {
                int duration = Integer.parseInt(durStr);
                if (duration < 60) {
                    JOptionPane.showMessageDialog(this, "Minimum exam duration is 60 minutes.");
                    return;
                }

                new Thread(() -> {
                    try {
                        // We send start and end to server, but server will reset them on publish
                        // anyway.
                        // However, we send the duration info via (end - start).
                        java.sql.Timestamp start = new java.sql.Timestamp(System.currentTimeMillis());
                        java.sql.Timestamp end = new java.sql.Timestamp(
                                System.currentTimeMillis() + (duration * 60000L));

                        boolean success = executeSafe(
                                () -> service.addSubject(name, code, start, end, currentUser.getId()));
                        SwingUtilities.invokeLater(() -> {
                            if (success)
                                JOptionPane.showMessageDialog(this,
                                        "Draft Exam Created!\nNow add questions, then wait for Reviewer to Approve and Publish.");
                            else
                                JOptionPane.showMessageDialog(this, "Failed to create exam (Duplicate code?)");
                        });
                    } catch (Exception ex) {
                        ex.printStackTrace();
                    }
                }).start();
            } catch (NumberFormatException e) {
                JOptionPane.showMessageDialog(this, "Invalid duration format.");
            }
        }
    }

    private void showAddQuestionDialog() {
        JTextField subjIdF = new JTextField(); // Ideally a dropdown, but ID/Code is faster to impl
        JTextArea qText = new JTextArea(3, 20);
        JTextField optA = new JTextField();
        JTextField optB = new JTextField();
        JTextField optC = new JTextField();
        JTextField optD = new JTextField();
        JTextField correct = new JTextField("A");

        Object[] msg = {
                "Subject ID (See Admin):", subjIdF,
                "Question:", new JScrollPane(qText),
                "Option A:", optA, "Option B:", optB, "Option C:", optC, "Option D:", optD,
                "Correct (A/B/C/D):", correct
        };

        int res = JOptionPane.showConfirmDialog(this, msg, "Add Question", JOptionPane.OK_CANCEL_OPTION);
        if (res == JOptionPane.OK_OPTION) {
            new Thread(() -> {
                try {
                    int sId = Integer.parseInt(subjIdF.getText());
                    boolean success = executeSafe(() -> service.addQuestion(sId, qText.getText(), optA.getText(),
                            optB.getText(), optC.getText(), optD.getText(), correct.getText()));
                    SwingUtilities.invokeLater(() -> {
                        if (success)
                            JOptionPane.showMessageDialog(this, "Question Added!");
                        else
                            JOptionPane.showMessageDialog(this, "Failed to add question.");
                    });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(this, "Error: " + ex.getMessage()));
                }
            }).start();
        }
    }
    // ---------------------------------------------------

    private void loadSubjectSelection() {
        cardLayout.show(mainPanel, "LOADING");
        SwingUtilities.invokeLater(() -> {
            if (mainPanel.getComponentCount() > 0) {
                // Check if panel already exists or just recreate
            }
            mainPanel.add(createSubjectSelectionPanel(), "SUBJECT_SELECT");
            cardLayout.show(mainPanel, "SUBJECT_SELECT");
        });
    }

    private JPanel createSubjectSelectionPanel() {
        JPanel mainPanel = new JPanel(new BorderLayout());
        mainPanel.setBackground(CLR_BG);

        // Header with logout button
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(CLR_CARD);
        header.setBorder(new EmptyBorder(15, 25, 15, 25));

        JLabel welcome = new JLabel("Welcome, " + currentUser.getFullName());
        welcome.setFont(new Font("Segoe UI", Font.BOLD, 18));
        welcome.setForeground(CLR_ACCENT);
        header.add(welcome, BorderLayout.WEST);

        JButton logoutBtn = new JButton("Logout");
        logoutBtn.setBackground(CLR_DANGER);
        logoutBtn.setForeground(Color.WHITE);
        logoutBtn.setFocusPainted(false);
        logoutBtn.addActionListener(e -> cardLayout.show(this.mainPanel, "LOGIN"));

        header.add(logoutBtn, BorderLayout.EAST);
        mainPanel.add(header, BorderLayout.NORTH);

        // Center panel with card
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBackground(CLR_BG);

        JPanel card = new JPanel(new GridBagLayout());
        card.setBackground(CLR_CARD);
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(60, 60, 80), 1),
                BorderFactory.createEmptyBorder(30, 40, 30, 40)));

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.insets = new Insets(10, 10, 10, 10);
        gbc.fill = GridBagConstraints.HORIZONTAL;

        JLabel title = new JLabel("Start Your Examination", SwingConstants.CENTER);
        title.setFont(new Font("Segoe UI", Font.BOLD, 22));
        title.setForeground(CLR_FG);

        JLabel instr = new JLabel("Enter the Access Code provided by your instructor", SwingConstants.CENTER);
        instr.setFont(new Font("Segoe UI", Font.PLAIN, 13));
        instr.setForeground(CLR_SUBTEXT);

        JTextField codeField = new JTextField(15);
        codeField.setFont(new Font("Monospaced", Font.BOLD, 20));
        codeField.setHorizontalAlignment(JTextField.CENTER);
        codeField.setPreferredSize(new Dimension(250, 45));

        JButton startBtn = createStyledButton("COMMENCE EXAM");
        startBtn.setBackground(CLR_SUCCESS);

        startBtn.addActionListener(e -> {
            String code = codeField.getText().trim();
            if (code.isEmpty()) {
                JOptionPane.showMessageDialog(panel, "Please enter a valid code.");
                return;
            }
            startExamFlow(code);
        });

        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.gridwidth = 2;
        card.add(title, gbc);

        gbc.gridy = 1;
        gbc.insets = new Insets(5, 10, 20, 10);
        card.add(instr, gbc);

        gbc.gridy = 2;
        gbc.insets = new Insets(10, 10, 20, 10);
        card.add(codeField, gbc);

        gbc.gridy = 3;
        card.add(startBtn, gbc);

        panel.add(card);
        mainPanel.add(panel, BorderLayout.CENTER);
        return mainPanel;
    }

    private void startExamFlow(String code) {
        cardLayout.show(mainPanel, "LOADING");
        new Thread(() -> {
            try {
                // 1. Validate Code
                common.Subject subject = executeSafe(() -> service.validateSubjectCode(code, currentUser.getId()));

                if (subject != null) {
                    // 2. Load Questions for this Subject
                    loadQuiz(subject);
                } else {
                    // Validation failed (invalid code or already completed)
                    SwingUtilities.invokeLater(() -> {
                        cardLayout.show(mainPanel, "SUBJECT_SELECT");
                    });
                }
            } catch (Exception e) {
                // Error handled in executeSafe usually, but for logic errors:
                SwingUtilities.invokeLater(() -> {
                    JOptionPane.showMessageDialog(this, "Error: " + e.getMessage(), "Access Denied",
                            JOptionPane.ERROR_MESSAGE);
                    cardLayout.show(mainPanel, "SUBJECT_SELECT");
                });
            }
        }).start();
    }

    // ---------------- REVIEWER DASHBOARD ----------------
    private void loadReviewerDashboard() {
        cardLayout.show(mainPanel, "LOADING");
        new Thread(() -> {
            SwingUtilities.invokeLater(() -> {
                mainPanel.add(createReviewerPanel(), "REVIEWER");
                cardLayout.show(mainPanel, "REVIEWER");
            });
        }).start();
    }

    private JPanel createReviewerPanel() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(CLR_BG);

        // Header
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(CLR_CARD);
        header.setBorder(new EmptyBorder(15, 20, 15, 20));

        JLabel titleLbl = new JLabel("Exam Reviewer Dashboard");
        titleLbl.setFont(new Font("Segoe UI", Font.BOLD, 22));
        titleLbl.setForeground(CLR_ACCENT);

        JButton logoutBtn = new JButton("Logout");
        logoutBtn.setBackground(CLR_DANGER);
        logoutBtn.setForeground(Color.WHITE);
        logoutBtn.setFocusPainted(false);
        logoutBtn.addActionListener(e -> cardLayout.show(mainPanel, "LOGIN"));

        header.add(titleLbl, BorderLayout.WEST);
        header.add(logoutBtn, BorderLayout.EAST);

        // Toolbar
        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 15, 15));
        toolbar.setBackground(CLR_BG);

        JButton refreshBtn = createStyledButton("REFRESH");
        toolbar.add(refreshBtn);

        JPanel topContainer = new JPanel();
        topContainer.setLayout(new BoxLayout(topContainer, BoxLayout.Y_AXIS));
        topContainer.setBackground(CLR_BG);
        topContainer.add(header);
        topContainer.add(toolbar);

        panel.add(topContainer, BorderLayout.NORTH);

        // Table showing pending exams
        String[] columns = { "ID", "Exam Name", "Code", "Status", "Questions", "Next Step" };
        javax.swing.table.DefaultTableModel model = new javax.swing.table.DefaultTableModel(columns, 0) {
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable table = new JTable(model);
        table.setRowHeight(30);
        table.setFont(new Font("Segoe UI", Font.PLAIN, 14));
        table.setShowGrid(true);
        table.setGridColor(Color.LIGHT_GRAY);
        table.getTableHeader().setFont(new Font("Segoe UI", Font.BOLD, 14));
        table.getTableHeader().setBackground(CLR_CARD);
        table.getTableHeader().setForeground(CLR_ACCENT);

        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(new EmptyBorder(10, 10, 10, 10));
        panel.add(scroll, BorderLayout.CENTER);

        // Action Panel
        JPanel actionPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 15, 10));
        actionPanel.setBackground(CLR_BG);

        JButton approveBtn = createStyledButton("APPROVE DRAFT");
        approveBtn.setBackground(CLR_SUCCESS); // Green

        JButton viewQuestionsBtn = createStyledButton("VIEW QUESTIONS");
        viewQuestionsBtn.setBackground(new Color(52, 152, 219)); // Blue

        JButton publishBtn = createStyledButton("PUBLISH EXAM");
        publishBtn.setBackground(new Color(155, 89, 182)); // Purple

        JButton deleteBtn = createStyledButton("DELETE EXAM");
        deleteBtn.setBackground(new Color(231, 76, 60)); // Red

        actionPanel.add(approveBtn);
        actionPanel.add(viewQuestionsBtn);
        actionPanel.add(publishBtn);
        actionPanel.add(deleteBtn);
        panel.add(actionPanel, BorderLayout.SOUTH);

        // Refresh logic
        java.awt.event.ActionListener refreshAction = e -> {
            new Thread(() -> {
                try {
                    List<common.Subject> exams = executeSafe(() -> service.getPendingExams());
                    SwingUtilities.invokeLater(() -> {
                        model.setRowCount(0);
                        if (exams != null) {
                            for (common.Subject exam : exams) {
                                int qCount = executeSafe(() -> service.getQuestionCount(exam.getId()));
                                String nextStep = "";
                                switch (exam.getStatus()) {
                                    case "PENDING_REVIEW":
                                        nextStep = "Needs Approval";
                                        break;
                                    case "APPROVED_FOR_QUESTIONS":
                                        nextStep = "Creator adding questions";
                                        break;
                                    case "QUESTIONS_PENDING":
                                        nextStep = "Ready to Publish";
                                        break;
                                    case "PUBLISHED":
                                        nextStep = "Live for students";
                                        break;
                                    default:
                                        nextStep = exam.getStatus();
                                }
                                model.addRow(new Object[] {
                                        exam.getId(),
                                        exam.getName(),
                                        exam.getAccessCode(),
                                        exam.getStatus(),
                                        qCount,
                                        nextStep
                                });
                            }
                        }
                    });
                } catch (Exception ex) {
                    ex.printStackTrace();
                }
            }).start();
        };

        refreshBtn.addActionListener(refreshAction);

        // Approve Draft Action
        approveBtn.addActionListener(e -> {
            int row = table.getSelectedRow();
            if (row != -1) {
                int id = (int) model.getValueAt(row, 0);
                String name = (String) model.getValueAt(row, 1);
                String status = (String) model.getValueAt(row, 3);

                if (!status.equals("PENDING_REVIEW")) {
                    JOptionPane.showMessageDialog(panel, "Only exams with PENDING_REVIEW status can be approved.");
                    return;
                }

                int confirm = JOptionPane.showConfirmDialog(panel,
                        "Approve exam '" + name + "'?\nCreator will be able to add questions.",
                        "Confirm Approval",
                        JOptionPane.YES_NO_OPTION);
                if (confirm == JOptionPane.YES_OPTION) {
                    new Thread(() -> {
                        boolean success = executeSafe(() -> service.approveExamDraft(id));
                        SwingUtilities.invokeLater(() -> {
                            if (success) {
                                JOptionPane.showMessageDialog(panel, "Exam approved! Creator can now add questions.");
                                refreshBtn.doClick();
                            } else {
                                JOptionPane.showMessageDialog(panel, "Failed to approve exam.");
                            }
                        });
                    }).start();
                }
            } else {
                JOptionPane.showMessageDialog(panel, "Select an exam first.");
            }
        });

        // View Questions Action
        viewQuestionsBtn.addActionListener(e -> {
            int row = table.getSelectedRow();
            if (row != -1) {
                int examId = (int) model.getValueAt(row, 0);
                String examName = (String) model.getValueAt(row, 1);
                new Thread(() -> {
                    List<Question> questions = executeSafe(() -> service.getQuestions(examId));
                    SwingUtilities.invokeLater(() -> showQuestionsDialog(examName, questions));
                }).start();
            } else {
                JOptionPane.showMessageDialog(panel, "Select an exam first.");
            }
        });

        // Publish Exam Action
        publishBtn.addActionListener(e -> {
            int row = table.getSelectedRow();
            if (row != -1) {
                int id = (int) model.getValueAt(row, 0);
                String name = (String) model.getValueAt(row, 1);
                String status = (String) model.getValueAt(row, 3);
                int qCount = (int) model.getValueAt(row, 4);

                if (!status.equals("QUESTIONS_PENDING")) {
                    JOptionPane.showMessageDialog(panel, "Only exams with QUESTIONS_PENDING status can be published.");
                    return;
                }

                if (qCount == 0) {
                    JOptionPane.showMessageDialog(panel, "Cannot publish exam with no questions!");
                    return;
                }

                int confirm = JOptionPane.showConfirmDialog(panel,
                        "Publish exam '" + name + "' with " + qCount
                                + " questions?\nStudents will be able to access it.",
                        "Confirm Publish",
                        JOptionPane.YES_NO_OPTION);
                if (confirm == JOptionPane.YES_OPTION) {
                    new Thread(() -> {
                        boolean success = executeSafe(() -> service.publishSubject(id));
                        SwingUtilities.invokeLater(() -> {
                            if (success) {
                                JOptionPane.showMessageDialog(panel, "Exam published successfully!");
                                refreshBtn.doClick();
                            } else {
                                JOptionPane.showMessageDialog(panel, "Failed to publish exam.");
                            }
                        });
                    }).start();
                }
            } else {
                JOptionPane.showMessageDialog(panel, "Select an exam first.");
            }
        });

        // Delete Exam Action
        deleteBtn.addActionListener(e -> {
            int row = table.getSelectedRow();
            if (row != -1) {
                int id = (int) model.getValueAt(row, 0);
                String name = (String) model.getValueAt(row, 1);

                int confirm = JOptionPane.showConfirmDialog(panel,
                        "DELETE exam '" + name
                                + "'?\nThis action cannot be undone!\nAll questions will also be deleted.",
                        "Confirm Delete",
                        JOptionPane.YES_NO_OPTION,
                        JOptionPane.WARNING_MESSAGE);
                if (confirm == JOptionPane.YES_OPTION) {
                    new Thread(() -> {
                        boolean success = executeSafe(() -> service.deleteSubject(id));
                        SwingUtilities.invokeLater(() -> {
                            if (success) {
                                JOptionPane.showMessageDialog(panel, "Exam deleted successfully.");
                                refreshBtn.doClick();
                            } else {
                                JOptionPane.showMessageDialog(panel, "Failed to delete exam.");
                            }
                        });
                    }).start();
                }
            } else {
                JOptionPane.showMessageDialog(panel, "Select an exam first.");
            }
        });

        // Initial load
        refreshBtn.doClick();

        return panel;
    }

    // ---------------- ADMIN DASHBOARD (Renamed from Teacher)
    // ----------------
    private void loadAdminDashboard() {
        cardLayout.show(mainPanel, "LOADING");
        new Thread(() -> {
            SwingUtilities.invokeLater(() -> {
                mainPanel.add(createAdminPanel(), "ADMIN");
                cardLayout.show(mainPanel, "ADMIN");
            });
        }).start();
    }

    private JPanel createAdminPanel() {
        JPanel panel = new JPanel(new BorderLayout(10, 10));
        panel.setBackground(CLR_BG);

        // Header
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(CLR_CARD);
        header.setBorder(new EmptyBorder(15, 20, 15, 20));

        JLabel titleLbl = new JLabel("Admin Dashboard");
        titleLbl.setForeground(CLR_ACCENT);
        titleLbl.setFont(new Font("Segoe UI", Font.BOLD, 22));

        JButton logoutBtn = new JButton("Logout");
        logoutBtn.setBackground(CLR_DANGER);
        logoutBtn.setForeground(Color.WHITE);
        logoutBtn.setFocusPainted(false);
        logoutBtn.addActionListener(e -> cardLayout.show(mainPanel, "LOGIN"));

        header.add(titleLbl, BorderLayout.WEST);
        header.add(logoutBtn, BorderLayout.EAST);
        panel.add(header, BorderLayout.NORTH);

        // Tabbed Pane
        JTabbedPane tabbedPane = new JTabbedPane();
        tabbedPane.setFont(new Font("Segoe UI", Font.BOLD, 14));
        tabbedPane.setBackground(CLR_BG); // Set tabbed pane background
        tabbedPane.setForeground(CLR_FG); // Set tabbed pane foreground

        // Tab 1: Results Overview
        tabbedPane.addTab("Exam Results", createResultsTab());

        // Tab 2: Master Student List
        tabbedPane.addTab("Student Directory", createStudentListTab());

        // Tab 3: Add User
        tabbedPane.addTab("Add User", createAddUserTab());

        panel.add(tabbedPane, BorderLayout.CENTER);
        return panel;
    }

    private JPanel createResultsTab() {
        JPanel panel = new JPanel(new BorderLayout(10, 10));
        panel.setBackground(CLR_BG);

        // Optimized Layout
        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 10)); // Reduced gap
        toolbar.setBackground(CLR_BG);

        // Exam Selector
        JLabel examLabel = new JLabel("Exam:");
        examLabel.setForeground(CLR_FG);
        JComboBox<common.Subject> examSelector = new JComboBox<>();
        examSelector.setPreferredSize(new Dimension(180, 30)); // Slightly smaller
        examSelector.setBackground(CLR_CARD);
        examSelector.setForeground(CLR_FG);

        JCheckBox showSubmittedOnly = new JCheckBox("Show Submitted Only");
        showSubmittedOnly.setBackground(CLR_BG);
        showSubmittedOnly.setForeground(CLR_FG);

        JTextField searchField = new JTextField(10); // Smaller width
        searchField.setBackground(CLR_CARD);
        searchField.setForeground(CLR_FG);
        searchField.setCaretColor(CLR_FG);
        JButton searchBtn = createStyledButton("SEARCH");
        JButton rankBtn = createStyledButton("RANK"); // Shorter text
        JButton refreshBtn = createStyledButton("REFRESH");
        JButton allowRetryBtn = createStyledButton("RESET"); // Shorter text
        allowRetryBtn.setBackground(CLR_SUCCESS); // Green

        toolbar.add(examLabel);
        toolbar.add(examSelector);
        toolbar.add(new JSeparator(SwingConstants.VERTICAL));
        toolbar.add(new JLabel("Find:"));
        toolbar.add(searchField);
        toolbar.add(searchBtn);
        toolbar.add(new JSeparator(SwingConstants.VERTICAL));
        toolbar.add(showSubmittedOnly); // Add to toolbar
        toolbar.add(rankBtn);
        toolbar.add(allowRetryBtn);
        toolbar.add(refreshBtn);

        panel.add(toolbar, BorderLayout.NORTH);

        // Table
        String[] columns = { "ID", "Student ID", "Name", "Department", "Score", "Submitted?" };
        javax.swing.table.DefaultTableModel model = new javax.swing.table.DefaultTableModel(columns, 0) {
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable table = new JTable(model);
        table.setRowHeight(30);
        table.setFont(new Font("Segoe UI", Font.PLAIN, 14));
        table.setShowGrid(true);
        table.setGridColor(Color.LIGHT_GRAY);
        table.getTableHeader().setFont(new Font("Segoe UI", Font.BOLD, 14));
        table.getTableHeader().setBackground(CLR_CARD);
        table.getTableHeader().setForeground(CLR_ACCENT);
        table.setBackground(CLR_CARD);
        table.setForeground(CLR_FG);
        table.setSelectionBackground(CLR_ACCENT.darker());
        table.setSelectionForeground(Color.WHITE);

        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(new EmptyBorder(0, 10, 10, 10));
        panel.add(scroll, BorderLayout.CENTER);

        // Load Exams into Selector
        new Thread(() -> {
            List<common.Subject> exams = executeSafe(() -> service.getAllSubjects());
            SwingUtilities.invokeLater(() -> {
                if (exams != null) {
                    for (common.Subject exam : exams) {
                        examSelector.addItem(exam);
                    }
                }
            });
        }).start();

        // Logic
        java.awt.event.ActionListener refreshAction = e -> {
            common.Subject selectedExam = (common.Subject) examSelector.getSelectedItem();
            if (selectedExam == null) {
                // Determine if this was an automatic refresh or user interaction
                // For safety, just return silently or log, but user sees "Select Exam"
                return;
            }

            new Thread(() -> {
                try {
                    List<User> students = executeSafe(() -> service.getStudentSubmissionsForExam(selectedExam.getId()));
                    SwingUtilities.invokeLater(() -> {
                        model.setRowCount(0);
                        if (students != null) {
                            String query = searchField.getText().trim().toLowerCase(); // TRIMMED
                            boolean onlySubmitted = showSubmittedOnly.isSelected(); // Checkbox state

                            if (e.getSource() == rankBtn) {
                                students.sort((s1, s2) -> Integer.compare(s2.getScore(), s1.getScore()));
                            } else {
                                students.sort((s1, s2) -> Integer.compare(s1.getId(), s2.getId()));
                            }

                            for (User s : students) {
                                // Filter by Submitted Only
                                if (onlySubmitted && !s.hasSubmitted()) {
                                    continue;
                                }

                                // Null checks for safety
                                String uname = s.getUsername() != null ? s.getUsername().toLowerCase() : "";
                                String fname = s.getFullName() != null ? s.getFullName().toLowerCase() : "";

                                if (!query.isEmpty() && !uname.contains(query) && !fname.contains(query)) {
                                    continue;
                                }
                                model.addRow(new Object[] { s.getId(), s.getUsername(), s.getFullName(),
                                        s.getDepartment(), s.getScore(), s.hasSubmitted() ? "YES" : "NO" });
                            }
                        }
                    });
                } catch (Exception ex) {
                    ex.printStackTrace();
                }
            }).start();
        };

        refreshBtn.addActionListener(refreshAction);
        searchBtn.addActionListener(refreshAction);
        searchField.addActionListener(refreshAction); // Enable Enter key
        rankBtn.addActionListener(refreshAction);
        examSelector.addActionListener(refreshAction);
        showSubmittedOnly.addActionListener(refreshAction); // Trigger on checkbox toggle

        allowRetryBtn.addActionListener(e -> {
            int row = table.getSelectedRow();
            if (row != -1) {
                int id = (int) model.getValueAt(row, 0);
                String name = (String) model.getValueAt(row, 2);

                common.Subject selectedExam = (common.Subject) examSelector.getSelectedItem();
                if (selectedExam == null) {
                    JOptionPane.showMessageDialog(panel, "Please select an exam context first.");
                    return;
                }

                int confirm = JOptionPane.showConfirmDialog(panel,
                        "Reset submission for " + name + " in exam '" + selectedExam.getName() + "'?",
                        "Confirm Reset",
                        JOptionPane.YES_NO_OPTION);

                if (confirm == JOptionPane.YES_OPTION) {
                    new Thread(() -> {
                        executeSafe(() -> service.resetStudentSubmission(id, selectedExam.getId()));
                        refreshBtn.doClick();
                    }).start();
                }
            } else {
                JOptionPane.showMessageDialog(panel, "Select a student row first.");
            }
        });

        return panel;
    }

    private JPanel createStudentListTab() {
        JPanel panel = new JPanel(new BorderLayout(10, 10));
        panel.setBackground(CLR_BG);

        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 10));
        toolbar.setBackground(CLR_BG);

        JTextField searchField = new JTextField(20);
        searchField.setBackground(CLR_CARD);
        searchField.setForeground(CLR_FG);
        searchField.setCaretColor(CLR_FG);
        JButton searchBtn = createStyledButton("SEARCH STUDENT");
        JButton refreshBtn = createStyledButton("REFRESH LIST");
        JButton syncBtn = createStyledButton("SYNC SERVER CSV");
        syncBtn.setBackground(new Color(52, 152, 219)); // Blue
        syncBtn.setToolTipText("Sync using students.CSV located on the SERVER");

        JButton uploadBtn = createStyledButton("UPLOAD LOCAL CSV");
        uploadBtn.setBackground(new Color(155, 89, 182)); // Purple
        uploadBtn.setToolTipText("Select a local CSV file and push to remote server");

        toolbar.add(new JLabel("Search ID/Name:"));
        toolbar.add(searchField);
        toolbar.add(searchBtn);
        toolbar.add(refreshBtn);
        toolbar.add(syncBtn);
        toolbar.add(uploadBtn);

        panel.add(toolbar, BorderLayout.NORTH);

        String[] columns = { "DBU ID", "Full Name", "Gender", "Department", "Program", "Admission", "Global Score" };
        javax.swing.table.DefaultTableModel model = new javax.swing.table.DefaultTableModel(columns, 0) {
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable table = new JTable(model);
        table.setRowHeight(30);
        table.setFont(new Font("Segoe UI", Font.PLAIN, 14));
        table.setShowGrid(true);
        table.setGridColor(Color.LIGHT_GRAY);
        table.getTableHeader().setFont(new Font("Segoe UI", Font.BOLD, 14));
        table.getTableHeader().setBackground(CLR_CARD);
        table.getTableHeader().setForeground(CLR_ACCENT);
        table.setBackground(CLR_CARD);
        table.setForeground(CLR_FG);
        table.setSelectionBackground(CLR_ACCENT.darker());
        table.setSelectionForeground(Color.WHITE);

        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(new EmptyBorder(0, 10, 10, 10));
        panel.add(scroll, BorderLayout.CENTER);

        java.awt.event.ActionListener refreshAction = e -> {
            new Thread(() -> {
                List<User> students = executeSafe(() -> service.getAllStudents());
                SwingUtilities.invokeLater(() -> {
                    model.setRowCount(0);
                    if (students != null) {
                        String query = searchField.getText().trim().toLowerCase();
                        for (User s : students) {
                            String uname = s.getUsername() != null ? s.getUsername().toLowerCase() : "";
                            String fname = s.getFullName() != null ? s.getFullName().toLowerCase() : "";
                            if (!query.isEmpty() && !uname.contains(query) && !fname.contains(query)) {
                                continue;
                            }
                            model.addRow(new Object[] {
                                    s.getUsername(),
                                    s.getFullName(),
                                    s.getGender(),
                                    s.getDepartment(),
                                    s.getProgram(),
                                    s.getAdmissionType(),
                                    s.getScore()
                            });
                        }
                    }
                });
            }).start();
        };

        refreshBtn.addActionListener(refreshAction);
        searchBtn.addActionListener(refreshAction);
        searchField.addActionListener(refreshAction);

        syncBtn.addActionListener(e -> {
            int confirm = JOptionPane.showConfirmDialog(panel,
                    "This will reload data from students.CSV ON THE SERVER.\nContinue?",
                    "Sync Server CSV", JOptionPane.YES_NO_OPTION);
            if (confirm == JOptionPane.YES_OPTION) {
                new Thread(() -> {
                    executeSafe(() -> service.forceImportStudents());
                    SwingUtilities.invokeLater(() -> {
                        JOptionPane.showMessageDialog(panel, "Server CSV Sync Completed!");
                        refreshBtn.doClick();
                    });
                }).start();
            }
        });

        uploadBtn.addActionListener(e -> {
            JFileChooser fileChooser = new JFileChooser();
            fileChooser.setDialogTitle("Select students.CSV");
            int userSelection = fileChooser.showOpenDialog(panel);
            if (userSelection == JFileChooser.APPROVE_OPTION) {
                java.io.File fileToUpload = fileChooser.getSelectedFile();
                new Thread(() -> {
                    try {
                        List<User> students = parseLocalCSV(fileToUpload);
                        if (students.isEmpty()) {
                            SwingUtilities.invokeLater(
                                    () -> JOptionPane.showMessageDialog(panel, "No valid data found in CSV."));
                            return;
                        }
                        boolean success = executeSafe(() -> service.importStudentsBatch(students));
                        SwingUtilities.invokeLater(() -> {
                            if (success) {
                                JOptionPane.showMessageDialog(panel,
                                        "Uploaded " + students.size() + " students to server!");
                                refreshBtn.doClick();
                            } else {
                                JOptionPane.showMessageDialog(panel, "Failed to upload students.");
                            }
                        });
                    } catch (Exception ex) {
                        SwingUtilities
                                .invokeLater(() -> JOptionPane.showMessageDialog(panel, "Error: " + ex.getMessage()));
                    }
                }).start();
            }
        });

        // Trigger load
        SwingUtilities.invokeLater(() -> refreshBtn.doClick());

        return panel;
    }

    private JPanel createAddUserTab() {
        JPanel panel = new JPanel(new BorderLayout(10, 10));
        panel.setBackground(CLR_BG);
        panel.setBorder(new EmptyBorder(10, 10, 10, 10));

        JTabbedPane tabs = new JTabbedPane();
        tabs.setBackground(CLR_BG);
        tabs.setForeground(CLR_FG);
        tabs.addTab("New Teacher", createTeacherForm());
        tabs.addTab("New Reviewer", createReviewerForm());
        tabs.addTab("New Student", createStudentForm());

        panel.add(tabs, BorderLayout.CENTER);
        return panel;
    }

    private JPanel createTeacherForm() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBackground(CLR_CARD);
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(10, 10, 10, 10);
        g.anchor = GridBagConstraints.WEST;

        JTextField userF = new JTextField(20);
        userF.setBackground(CLR_BG);
        userF.setForeground(CLR_FG);
        userF.setCaretColor(CLR_FG);
        JPasswordField passF = new JPasswordField(20);
        passF.setBackground(CLR_BG);
        passF.setForeground(CLR_FG);
        passF.setCaretColor(CLR_FG);
        JTextField nameF = new JTextField(20);
        nameF.setBackground(CLR_BG);
        nameF.setForeground(CLR_FG);
        nameF.setCaretColor(CLR_FG);
        JTextField deptF = new JTextField(20);
        deptF.setBackground(CLR_BG);
        deptF.setForeground(CLR_FG);
        deptF.setCaretColor(CLR_FG);
        JButton btn = createStyledButton("Create Teacher");

        // UI Helper for rows
        addFormRow(p, g, 0, "Username:", userF);
        addFormRow(p, g, 1, "Password:", passF);
        addFormRow(p, g, 2, "Full Name:", nameF);
        addFormRow(p, g, 3, "Department:", deptF);

        g.gridx = 1;
        g.gridy = 4;
        g.anchor = GridBagConstraints.EAST;
        g.fill = GridBagConstraints.NONE;
        p.add(btn, g);

        btn.addActionListener(e -> {
            String u = userF.getText().trim();
            String pwd = new String(passF.getPassword());
            String n = nameF.getText().trim();
            String d = deptF.getText().trim();
            if (u.isEmpty() || pwd.isEmpty()) {
                JOptionPane.showMessageDialog(p, "Username and Password required.");
                return;
            }

            new Thread(() -> {
                boolean ok = executeSafe(() -> service.addTeacher(u, pwd, n, d));
                SwingUtilities.invokeLater(() -> {
                    if (ok) {
                        JOptionPane.showMessageDialog(p, "Teacher Account Created!");
                        userF.setText("");
                        passF.setText("");
                        nameF.setText("");
                        deptF.setText("");
                    } else {
                        JOptionPane.showMessageDialog(p, "Failed to create account (Username taken?)");
                    }
                });
            }).start();
        });
        return p;
    }

    private JPanel createReviewerForm() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBackground(CLR_CARD);
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(10, 10, 10, 10);
        g.anchor = GridBagConstraints.WEST;

        JTextField userF = new JTextField(20);
        userF.setBackground(CLR_BG);
        userF.setForeground(CLR_FG);
        userF.setCaretColor(CLR_FG);
        JPasswordField passF = new JPasswordField(20);
        passF.setBackground(CLR_BG);
        passF.setForeground(CLR_FG);
        passF.setCaretColor(CLR_FG);
        JTextField nameF = new JTextField(20);
        nameF.setBackground(CLR_BG);
        nameF.setForeground(CLR_FG);
        nameF.setCaretColor(CLR_FG);
        JButton btn = createStyledButton("Create Reviewer");

        addFormRow(p, g, 0, "Username:", userF);
        addFormRow(p, g, 1, "Password:", passF);
        addFormRow(p, g, 2, "Full Name:", nameF);

        g.gridx = 1;
        g.gridy = 3;
        g.anchor = GridBagConstraints.EAST;
        p.add(btn, g);

        btn.addActionListener(e -> {
            String u = userF.getText().trim();
            String pwd = new String(passF.getPassword());
            String n = nameF.getText().trim();
            if (u.isEmpty() || pwd.isEmpty()) {
                JOptionPane.showMessageDialog(p, "Username and Password required.");
                return;
            }

            new Thread(() -> {
                boolean ok = executeSafe(() -> service.addReviewer(u, pwd, n));
                SwingUtilities.invokeLater(() -> {
                    if (ok) {
                        JOptionPane.showMessageDialog(p, "Reviewer Account Created!");
                        userF.setText("");
                        passF.setText("");
                        nameF.setText("");
                    } else {
                        JOptionPane.showMessageDialog(p, "Failed to create account (Username taken?)");
                    }
                });
            }).start();
        });
        return p;
    }

    private JPanel createStudentForm() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBackground(CLR_CARD);
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(10, 10, 10, 10);
        g.anchor = GridBagConstraints.WEST;

        JTextField userF = new JTextField(20);
        userF.setBackground(CLR_BG);
        userF.setForeground(CLR_FG);
        userF.setCaretColor(CLR_FG);
        JPasswordField passF = new JPasswordField(20);
        passF.setBackground(CLR_BG);
        passF.setForeground(CLR_FG);
        passF.setCaretColor(CLR_FG);
        JTextField nameF = new JTextField(20);
        nameF.setBackground(CLR_BG);
        nameF.setForeground(CLR_FG);
        nameF.setCaretColor(CLR_FG);
        JTextField deptF = new JTextField(20);
        deptF.setBackground(CLR_BG);
        deptF.setForeground(CLR_FG);
        deptF.setCaretColor(CLR_FG);
        String[] genders = { "Male", "Female" };
        JComboBox<String> genderBox = new JComboBox<>(genders);
        genderBox.setBackground(CLR_BG);
        genderBox.setForeground(CLR_FG);

        JButton btn = createStyledButton("Create Student");

        addFormRow(p, g, 0, "Student ID (User):", userF);
        addFormRow(p, g, 1, "Password:", passF);
        addFormRow(p, g, 2, "Full Name:", nameF);
        addFormRow(p, g, 3, "Department:", deptF);

        g.gridx = 0;
        g.gridy = 4;
        JLabel l = new JLabel("Gender:");
        l.setForeground(CLR_FG);
        p.add(l, g);
        g.gridx = 1;
        p.add(genderBox, g);

        g.gridx = 1;
        g.gridy = 5;
        g.anchor = GridBagConstraints.EAST;
        p.add(btn, g);

        btn.addActionListener(e -> {
            String u = userF.getText().trim();
            String pwd = new String(passF.getPassword());
            String n = nameF.getText().trim();
            String d = deptF.getText().trim();
            String gen = (String) genderBox.getSelectedItem();

            if (u.isEmpty() || pwd.isEmpty()) {
                JOptionPane.showMessageDialog(p, "Username and Password required.");
                return;
            }

            new Thread(() -> {
                boolean ok = executeSafe(() -> service.addStudent(u, pwd, n, d, gen));
                SwingUtilities.invokeLater(() -> {
                    if (ok) {
                        JOptionPane.showMessageDialog(p, "Student Account Created!");
                        userF.setText("");
                        passF.setText("");
                        nameF.setText("");
                        deptF.setText("");
                    } else {
                        JOptionPane.showMessageDialog(p, "Failed to create account (ID taken?)");
                    }
                });
            }).start();
        });
        return p;
    }

    private void addFormRow(JPanel p, GridBagConstraints g, int row, String label, JComponent comp) {
        g.gridx = 0;
        g.gridy = row;
        JLabel l = new JLabel(label);
        l.setForeground(CLR_FG);
        p.add(l, g);
        g.gridx = 1;
        p.add(comp, g);
    }
    // ---------------------------------------------------

    private void loadQuiz(common.Subject subject) {
        cardLayout.show(mainPanel, "LOADING");
        new Thread(() -> {
            List<Question> questions = executeSafe(() -> service.getQuestions(subject.getId()));

            // Then Get Shuffle Logic (Code Migration)
            common.ShuffleStrategy shuffler = executeSafe(() -> service.getShuffleStrategy());

            if (questions != null) {
                if (shuffler != null) {
                    System.out.println("Applying Migrated Shuffle Logic...");
                    shuffler.shuffle(questions);
                }

                SwingUtilities.invokeLater(() -> {
                    mainPanel.add(createQuizPanel(questions, subject), "QUIZ");
                    cardLayout.show(mainPanel, "QUIZ");
                });
            }
        }).start();
    }

    private JPanel createQuizPanel(List<Question> questions, common.Subject subject) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(CLR_BG);

        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBackground(CLR_BG);
        content.setBorder(new EmptyBorder(20, 20, 20, 20));

        Map<Integer, ButtonGroup> answerGroups = new HashMap<>();

        for (Question q : questions) {
            JPanel qPanel = new JPanel(new BorderLayout());
            qPanel.setBackground(CLR_CARD);
            qPanel.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(new Color(60, 60, 80), 1),
                    new EmptyBorder(15, 15, 15, 15)));
            qPanel.setMaximumSize(new Dimension(800, 200));

            JLabel qText = new JLabel("<html><body style='width: 600px;'>Q: " + q.getText() + "</body></html>");
            qText.setForeground(CLR_FG);
            qText.setFont(new Font("Segoe UI", Font.BOLD, 15));
            qPanel.add(qText, BorderLayout.NORTH);

            JPanel optionsPanel = new JPanel(new GridLayout(2, 2, 10, 10));
            optionsPanel.setBackground(CLR_CARD);
            optionsPanel.setBorder(new EmptyBorder(10, 0, 0, 0));

            JRadioButton rA = createRadio(q.getOptionA());
            JRadioButton rB = createRadio(q.getOptionB());
            JRadioButton rC = createRadio(q.getOptionC());
            JRadioButton rD = createRadio(q.getOptionD());

            rA.setActionCommand("A");
            rB.setActionCommand("B");
            rC.setActionCommand("C");
            rD.setActionCommand("D");

            ButtonGroup bg = new ButtonGroup();
            bg.add(rA);
            bg.add(rB);
            bg.add(rC);
            bg.add(rD);
            answerGroups.put(q.getId(), bg);

            optionsPanel.add(rA);
            optionsPanel.add(rB);
            optionsPanel.add(rC);
            optionsPanel.add(rD);
            qPanel.add(optionsPanel, BorderLayout.CENTER);

            content.add(qPanel);
            content.add(Box.createVerticalStrut(20));
        }

        JScrollPane scroll = new JScrollPane(content);
        scroll.setBorder(null);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        panel.add(scroll, BorderLayout.CENTER);

        // Header with Countdown
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(CLR_CARD);
        header.setBorder(new EmptyBorder(15, 25, 15, 25));

        JLabel titleLbl = new JLabel(subject.getName());
        titleLbl.setForeground(CLR_ACCENT);
        titleLbl.setFont(new Font("Segoe UI", Font.BOLD, 18));

        JLabel timeLbl = new JLabel("TIME REMAINING: --:--:--");
        timeLbl.setForeground(CLR_DANGER);
        timeLbl.setFont(new Font("Consolas", Font.BOLD, 18));

        header.add(titleLbl, BorderLayout.WEST);
        header.add(timeLbl, BorderLayout.EAST);
        panel.add(header, BorderLayout.NORTH);

        // Start Countdown Timer
        new Thread(() -> {
            try {
                Long serverTimeObj = executeSafe(() -> service.getServerTime());
                if (serverTimeObj == null)
                    return;

                long serverTimeAtStart = serverTimeObj;
                long localTimeAtStart = System.currentTimeMillis();
                long offset = serverTimeAtStart - localTimeAtStart;
                long endTime = subject.getEndTime().getTime();

                SwingUtilities.invokeLater(() -> {
                    Timer timer = new Timer(1000, null);
                    timer.addActionListener(e -> {
                        long currentServerTime = System.currentTimeMillis() + offset;
                        long remaining = endTime - currentServerTime;

                        if (remaining <= 0) {
                            timer.stop();
                            timeLbl.setText("TIME EXPIRED!");
                            JOptionPane.showMessageDialog(panel, "Time is up! Submitting your answers automatically.",
                                    "Time Ended", JOptionPane.WARNING_MESSAGE);
                            submitAnswers(answerGroups, subject.getId());
                        } else {
                            long h = (remaining / 3600000);
                            long m = (remaining / 60000) % 60;
                            long s = (remaining / 1000) % 60;
                            timeLbl.setText(String.format("TIME REMAINING: %02d:%02d:%02d", h, m, s));
                        }
                    });
                    timer.start();
                });
            } catch (Exception e) {
                e.printStackTrace();
            }
        }).start();

        JButton submitBtn = createStyledButton("Complete Examination");
        submitBtn.addActionListener(e -> {
            int confirm = JOptionPane.showConfirmDialog(panel, "Are you sure you want to submit?", "Confirm Submission",
                    JOptionPane.YES_NO_OPTION);
            if (confirm == JOptionPane.YES_OPTION) {
                submitAnswers(answerGroups, subject.getId());
            }
        });

        JPanel btnPanel = new JPanel();
        btnPanel.setBackground(CLR_BG);
        btnPanel.setBorder(new EmptyBorder(20, 20, 20, 20));
        btnPanel.add(submitBtn);
        panel.add(btnPanel, BorderLayout.SOUTH);

        return panel;
    }

    private void submitAnswers(Map<Integer, ButtonGroup> groups, int subjectId) {
        Map<Integer, String> answers = new HashMap<>();
        for (Map.Entry<Integer, ButtonGroup> entry : groups.entrySet()) {
            ButtonModel bm = entry.getValue().getSelection();
            if (bm != null) {
                answers.put(entry.getKey(), bm.getActionCommand());
            }
        }

        new Thread(() -> {
            Integer score = executeSafe(() -> service.submitMockQuiz(currentUser.getId(), subjectId, answers));
            SwingUtilities.invokeLater(() -> {
                if (score != null) {
                    JOptionPane.showMessageDialog(this, "Quiz Completed!\nYour Score: " + score);
                    cardLayout.show(mainPanel, "LOGIN"); // Go back to start
                }
            });
        }).start();
    }

    // Admin Question Viewer
    private void showQuestionsDialog(String examName, List<Question> questions) {
        JDialog dialog = new JDialog(this, "Questions for: " + examName, true);
        dialog.setSize(700, 500);
        dialog.setLocationRelativeTo(this);

        JPanel mainPanel = new JPanel(new BorderLayout(10, 10));
        mainPanel.setBackground(CLR_BG);
        mainPanel.setBorder(new EmptyBorder(15, 15, 15, 15));

        JLabel titleLbl = new JLabel("Review Questions (" + questions.size() + " total)");
        titleLbl.setFont(new Font("Segoe UI", Font.BOLD, 18));
        titleLbl.setForeground(CLR_FG);
        mainPanel.add(titleLbl, BorderLayout.NORTH);

        // Questions list
        JPanel questionsPanel = new JPanel();
        questionsPanel.setLayout(new BoxLayout(questionsPanel, BoxLayout.Y_AXIS));
        questionsPanel.setBackground(CLR_BG);

        int qNum = 1;
        for (Question q : questions) {
            JPanel qPanel = new JPanel();
            qPanel.setLayout(new BoxLayout(qPanel, BoxLayout.Y_AXIS));
            qPanel.setBackground(CLR_CARD);
            qPanel.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(new Color(60, 60, 80), 1),
                    new EmptyBorder(10, 10, 10, 10)));
            qPanel.setAlignmentX(Component.LEFT_ALIGNMENT);

            JLabel qText = new JLabel("<html><b>Q" + qNum + ":</b> " + q.getText() + "</html>");
            qText.setFont(new Font("Segoe UI", Font.PLAIN, 14));
            qText.setForeground(CLR_FG);
            qPanel.add(qText);

            qPanel.add(Box.createVerticalStrut(8));

            JLabel optA = new JLabel("  A) " + q.getOptionA());
            JLabel optB = new JLabel("  B) " + q.getOptionB());
            JLabel optC = new JLabel("  C) " + q.getOptionC());
            JLabel optD = new JLabel("  D) " + q.getOptionD());

            optA.setFont(new Font("Segoe UI", Font.PLAIN, 13));
            optB.setFont(new Font("Segoe UI", Font.PLAIN, 13));
            optC.setFont(new Font("Segoe UI", Font.PLAIN, 13));
            optD.setFont(new Font("Segoe UI", Font.PLAIN, 13));

            optA.setForeground(CLR_SUBTEXT);
            optB.setForeground(CLR_SUBTEXT);
            optC.setForeground(CLR_SUBTEXT);
            optD.setForeground(CLR_SUBTEXT);

            qPanel.add(optA);
            qPanel.add(optB);
            qPanel.add(optC);
            qPanel.add(optD);

            questionsPanel.add(qPanel);
            questionsPanel.add(Box.createVerticalStrut(10));
            qNum++;
        }

        JScrollPane scroll = new JScrollPane(questionsPanel);
        scroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_ALWAYS);
        mainPanel.add(scroll, BorderLayout.CENTER);

        JButton closeBtn = createStyledButton("Close");
        closeBtn.addActionListener(e -> dialog.dispose());

        JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.CENTER));
        btnPanel.setBackground(CLR_BG);
        btnPanel.add(closeBtn);
        mainPanel.add(btnPanel, BorderLayout.SOUTH);

        dialog.add(mainPanel);
        dialog.setVisible(true);
    }

    // UI Helpers
    private java.util.List<common.User> parseLocalCSV(java.io.File csvFile) throws Exception {
        java.util.List<common.User> list = new java.util.ArrayList<>();
        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(csvFile))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.trim().isEmpty() || line.startsWith("//"))
                    continue;
                String[] parts = line.split("\t");
                if (parts.length > 0 && parts[0].equalsIgnoreCase("Default User Name"))
                    continue;
                if (parts.length < 9)
                    continue;

                String dbuId = parts[0].trim();
                String firstName = parts[2].trim();
                String fatherName = parts[3].trim();
                String gfatherName = parts[4].trim();
                String gender = parts[5].trim();
                String admission = parts[6].trim();
                String program = parts[7].trim();
                String department = parts[8].trim();

                String fullName = firstName + " " + fatherName + " " + gfatherName;

                common.User u = new common.User(0, dbuId, "STUDENT", fullName, department);
                u.setGender(gender);
                u.setAdmissionType(admission);
                u.setProgram(program);
                list.add(u);
            }
        }
        return list;
    }

    private JRadioButton createRadio(String text) {
        JRadioButton r = new JRadioButton(text);
        r.setBackground(CLR_CARD);
        r.setForeground(CLR_FG);
        r.setFont(new Font("Segoe UI", Font.PLAIN, 14));
        r.setFocusPainted(false);
        return r;
    }

    private JButton createStyledButton(String text) {
        JButton b = new JButton(text);
        b.setFont(new Font("Segoe UI", Font.BOLD, 14));
        b.setBackground(CLR_ACCENT);
        b.setForeground(Color.WHITE);
        b.setFocusPainted(false);
        b.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(CLR_ACCENT.darker(), 1),
                BorderFactory.createEmptyBorder(10, 20, 10, 20)));
        b.setCursor(new Cursor(Cursor.HAND_CURSOR));

        // Hover Effect
        b.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseEntered(java.awt.event.MouseEvent evt) {
                b.setBackground(CLR_ACCENT.brighter());
            }

            public void mouseExited(java.awt.event.MouseEvent evt) {
                b.setBackground(CLR_ACCENT);
            }
        });

        return b;
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            new QuizClient().setVisible(true);
        });
    }
}
