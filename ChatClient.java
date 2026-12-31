import java.awt.BorderLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.Socket;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

public final class ChatClient implements ActionListener {
    private static final String DEFAULT_HOST = "127.0.0.1";
    private static final int DEFAULT_PORT = 1201;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");

    private final String host;
    private final int port;
    private final JFrame frame;
    private final JLabel statusLabel;
    private final JButton reconnectButton;
    private final JTextArea chatArea;
    private final JTextField messageField;
    private final JButton sendButton;

    private final Object connectionLock = new Object();
    private final AtomicBoolean isShuttingDown = new AtomicBoolean(false);
    private final AtomicBoolean isConnecting = new AtomicBoolean(false);
    private final AtomicBoolean localDisconnect = new AtomicBoolean(false);
    private final ExecutorService sendExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "chat-client-sender");
        t.setDaemon(true);
        return t;
    });

    private volatile Socket socket;
    private volatile DataInputStream input;
    private volatile DataOutputStream output;

    public ChatClient(String host, int port) {
        this.host = host;
        this.port = port;

        frame = new JFrame("SwingSocket Chat - Client");
        frame.setSize(460, 500);
        frame.setLocation(600, 120);
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);

        statusLabel = new JLabel("Connecting to " + host + ":" + port + "...");
        reconnectButton = new JButton("Reconnect");
        reconnectButton.setEnabled(false);
        reconnectButton.addActionListener(e -> startConnection());

        JPanel topPanel = new JPanel(new BorderLayout(6, 0));
        topPanel.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 8));
        topPanel.add(statusLabel, BorderLayout.CENTER);
        topPanel.add(reconnectButton, BorderLayout.EAST);

        chatArea = new JTextArea();
        chatArea.setEditable(false);
        chatArea.setLineWrap(true);
        chatArea.setWrapStyleWord(true);
        chatArea.setMargin(new Insets(8, 8, 8, 8));

        messageField = new JTextField();
        messageField.setEditable(false);
        messageField.addActionListener(this);

        sendButton = new JButton("Send");
        sendButton.setEnabled(false);
        sendButton.addActionListener(this);

        JPanel bottomPanel = new JPanel(new BorderLayout(6, 0));
        bottomPanel.setBorder(BorderFactory.createEmptyBorder(6, 8, 8, 8));
        bottomPanel.add(messageField, BorderLayout.CENTER);
        bottomPanel.add(sendButton, BorderLayout.EAST);

        frame.setLayout(new BorderLayout());
        frame.add(topPanel, BorderLayout.NORTH);
        frame.add(new JScrollPane(chatArea), BorderLayout.CENTER);
        frame.add(bottomPanel, BorderLayout.SOUTH);

        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                shutdown();
            }
        });

        frame.setVisible(true);
        startConnection();
    }

    private void startConnection() {
        if (isShuttingDown.get() || !isConnecting.compareAndSet(false, true)) {
            return;
        }

        setReconnectEnabled(false);
        setInputEnabled(false);
        updateStatus("Connecting to " + host + ":" + port + "...");
        appendToChat("Connecting to server at " + host + ":" + port + "...");

        Thread connectionThread = new Thread(this::runConnection, "chat-client-reader");
        connectionThread.setDaemon(true);
        connectionThread.start();
    }

    private void runConnection() {
        localDisconnect.set(false);
        boolean cleanDisconnect = false;
        try {
            Socket clientSocket = new Socket(host, port);
            DataInputStream in = new DataInputStream(clientSocket.getInputStream());
            DataOutputStream out = new DataOutputStream(clientSocket.getOutputStream());

            synchronized (connectionLock) {
                if (isShuttingDown.get()) {
                    clientSocket.close();
                    return;
                }
                this.socket = clientSocket;
                this.input = in;
                this.output = out;
            }

            updateStatus("Connected");
            appendToChat("Connected to server!");
            setInputEnabled(true);

            while (!isShuttingDown.get()) {
                String msgIn = in.readUTF();
                if (msgIn.equalsIgnoreCase("exit")) {
                    appendToChat("Server has ended the chat.");
                    cleanDisconnect = true;
                    break;
                }
                appendToChat("Server: " + msgIn);
            }
        } catch (ConnectException ce) {
            if (!isShuttingDown.get()) {
                appendToChat("Could not connect: server is not running on " + host + ":" + port + ".");
            }
        } catch (EOFException eof) {
            if (!isShuttingDown.get()) {
                appendToChat("Server closed the connection.");
            }
        } catch (IOException e) {
            if (!isShuttingDown.get() && !localDisconnect.get()) {
                appendToChat("Connection error: " + e.getMessage());
            }
        } finally {
            closeConnection();
            isConnecting.set(false);
            if (!isShuttingDown.get()) {
                setInputEnabled(false);
                updateStatus("Disconnected");
                setReconnectEnabled(true);
                if (!cleanDisconnect && !localDisconnect.get()) {
                    appendToChat("Click Reconnect once the server is available.");
                }
            }
        }
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        String msgOut = messageField.getText().trim();
        if (msgOut.isEmpty()) {
            return;
        }

        messageField.setText("");

        sendExecutor.execute(() -> {
            try {
                synchronized (connectionLock) {
                    if (this.output == null || this.socket == null || this.socket.isClosed()) {
                        appendToChat("Not connected to server.");
                        setInputEnabled(false);
                        return;
                    }
                    this.output.writeUTF(msgOut);
                    this.output.flush();
                }

                if (msgOut.equalsIgnoreCase("exit")) {
                    localDisconnect.set(true);
                    appendToChat("You left the chat.");
                    closeConnection();
                    setInputEnabled(false);
                    updateStatus("Disconnected");
                    setReconnectEnabled(true);
                } else {
                    appendToChat("Client: " + msgOut);
                }
            } catch (IOException ex) {
                if (!isShuttingDown.get()) {
                    appendToChat("Error sending message: " + ex.getMessage());
                }
            }
        });
    }

    private void closeConnection() {
        DataInputStream in;
        DataOutputStream out;
        Socket s;
        synchronized (connectionLock) {
            in = this.input;
            out = this.output;
            s = this.socket;
            this.input = null;
            this.output = null;
            this.socket = null;
        }

        try {
            if (out != null) {
                out.close();
            }
        } catch (IOException ignored) {
        }
        try {
            if (in != null) {
                in.close();
            }
        } catch (IOException ignored) {
        }
        try {
            if (s != null && !s.isClosed()) {
                s.close();
            }
        } catch (IOException ignored) {
        }
    }

    private void shutdown() {
        if (!isShuttingDown.compareAndSet(false, true)) {
            return;
        }

        setInputEnabled(false);
        setReconnectEnabled(false);
        closeConnection();
        sendExecutor.shutdownNow();

        SwingUtilities.invokeLater(() -> {
            frame.dispose();
            System.exit(0);
        });
    }

    private void appendToChat(String message) {
        String timestamp = LocalTime.now().format(TIME_FORMAT);
        SwingUtilities.invokeLater(() -> {
            chatArea.append("[" + timestamp + "] " + message + "\n");
            chatArea.setCaretPosition(chatArea.getDocument().getLength());
        });
    }

    private void updateStatus(String status) {
        SwingUtilities.invokeLater(() -> {
            statusLabel.setText(status);
            frame.setTitle("SwingSocket Chat - Client (" + status + ")");
        });
    }

    private void setInputEnabled(boolean enabled) {
        SwingUtilities.invokeLater(() -> {
            messageField.setEditable(enabled);
            sendButton.setEnabled(enabled);
            if (enabled) {
                messageField.requestFocusInWindow();
            }
        });
    }

    private void setReconnectEnabled(boolean enabled) {
        SwingUtilities.invokeLater(() -> reconnectButton.setEnabled(enabled));
    }

    private static int parsePort(String rawPort) {
        try {
            int parsed = Integer.parseInt(rawPort);
            if (parsed < 1 || parsed > 65535) {
                throw new IllegalArgumentException("Port must be between 1 and 65535.");
            }
            return parsed;
        } catch (IllegalArgumentException ex) {
            System.err.println("Invalid port '" + rawPort + "'. Using default port " + DEFAULT_PORT + ".");
            return DEFAULT_PORT;
        }
    }

    public static void main(String[] args) {
        String host = args.length >= 1 ? args[0] : DEFAULT_HOST;
        int port = args.length >= 2 ? parsePort(args[1]) : DEFAULT_PORT;
        SwingUtilities.invokeLater(() -> new ChatClient(host, port));
    }
}
