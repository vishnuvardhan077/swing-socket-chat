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
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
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

public final class ChatServer implements ActionListener {
    private static final int DEFAULT_PORT = 1201;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");

    private final int port;
    private final JFrame frame;
    private final JLabel statusLabel;
    private final JTextArea chatArea;
    private final JTextField messageField;
    private final JButton sendButton;

    private final Object connectionLock = new Object();
    private final AtomicBoolean isShuttingDown = new AtomicBoolean(false);
    private final ExecutorService sendExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "chat-server-sender");
        t.setDaemon(true);
        return t;
    });

    private volatile ServerSocket serverSocket;
    private volatile Socket socket;
    private volatile DataInputStream input;
    private volatile DataOutputStream output;

    public ChatServer(int port) {
        this.port = port;

        frame = new JFrame("SwingSocket Chat - Server");
        frame.setSize(460, 500);
        frame.setLocation(120, 120);
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);

        statusLabel = new JLabel("Starting server on port " + port + "...");
        statusLabel.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));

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
        frame.add(statusLabel, BorderLayout.NORTH);
        frame.add(new JScrollPane(chatArea), BorderLayout.CENTER);
        frame.add(bottomPanel, BorderLayout.SOUTH);

        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                shutdown();
            }
        });

        frame.setVisible(true);

        Thread serverThread = new Thread(this::startServer, "chat-server-listener");
        serverThread.setDaemon(true);
        serverThread.start();
    }

    private void startServer() {
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(port));
            this.serverSocket = ss;

            updateStatus("Waiting for client on port " + port + "...");
            appendToChat("Server started on port " + port + ". Waiting for a client...");

            while (!isShuttingDown.get()) {
                Socket clientSocket;
                try {
                    clientSocket = ss.accept();
                } catch (SocketException se) {
                    if (isShuttingDown.get()) {
                        break;
                    }
                    throw se;
                }

                handleClient(clientSocket);
            }
        } catch (IOException e) {
            if (!isShuttingDown.get()) {
                updateStatus("Server error");
                appendToChat("Server error: " + e.getMessage());
            }
        } finally {
            closeServerSocket();
        }
    }

    private void handleClient(Socket clientSocket) {
        try {
            DataInputStream in = new DataInputStream(clientSocket.getInputStream());
            DataOutputStream out = new DataOutputStream(clientSocket.getOutputStream());

            synchronized (connectionLock) {
                this.socket = clientSocket;
                this.input = in;
                this.output = out;
            }

            updateStatus("Connected to " + clientSocket.getInetAddress().getHostAddress());
            appendToChat("Client connected (" + clientSocket.getInetAddress().getHostAddress() + ").");
            setInputEnabled(true);

            while (!isShuttingDown.get()) {
                String msgIn = in.readUTF();
                if (msgIn.equalsIgnoreCase("exit")) {
                    appendToChat("Client has left the chat.");
                    break;
                }
                appendToChat("Client: " + msgIn);
            }
        } catch (EOFException eof) {
            if (!isShuttingDown.get()) {
                appendToChat("Client disconnected.");
            }
        } catch (IOException e) {
            if (!isShuttingDown.get()) {
                appendToChat("Connection error: " + e.getMessage());
            }
        } finally {
            closeClientConnection();
            if (!isShuttingDown.get()) {
                setInputEnabled(false);
                updateStatus("Waiting for client on port " + port + "...");
                appendToChat("Waiting for a new client...");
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
            DataOutputStream out;
            Socket activeSocket;
            synchronized (connectionLock) {
                out = this.output;
                activeSocket = this.socket;
            }

            if (out == null || activeSocket == null || activeSocket.isClosed()) {
                appendToChat("No active client connection.");
                setInputEnabled(false);
                return;
            }

            try {
                synchronized (connectionLock) {
                    if (this.output == null) {
                        return;
                    }
                    this.output.writeUTF(msgOut);
                    this.output.flush();
                }

                if (msgOut.equalsIgnoreCase("exit")) {
                    appendToChat("Server is shutting down...");
                    shutdown();
                } else {
                    appendToChat("Server: " + msgOut);
                }
            } catch (IOException ex) {
                if (!isShuttingDown.get()) {
                    appendToChat("Error sending message: " + ex.getMessage());
                }
            }
        });
    }

    private void closeClientConnection() {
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

    private void closeServerSocket() {
        ServerSocket ss = this.serverSocket;
        this.serverSocket = null;
        try {
            if (ss != null && !ss.isClosed()) {
                ss.close();
            }
        } catch (IOException ignored) {
        }
    }

    private void shutdown() {
        if (!isShuttingDown.compareAndSet(false, true)) {
            return;
        }

        setInputEnabled(false);
        updateStatus("Stopped");
        closeClientConnection();
        closeServerSocket();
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
            frame.setTitle("SwingSocket Chat - Server (" + status + ")");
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

    private static int parsePort(String[] args) {
        if (args.length == 0) {
            return DEFAULT_PORT;
        }
        try {
            int parsed = Integer.parseInt(args[0]);
            if (parsed < 1 || parsed > 65535) {
                throw new IllegalArgumentException("Port must be between 1 and 65535.");
            }
            return parsed;
        } catch (IllegalArgumentException ex) {
            System.err.println("Invalid port '" + args[0] + "'. Using default port " + DEFAULT_PORT + ".");
            return DEFAULT_PORT;
        }
    }

    public static void main(String[] args) {
        int port = parsePort(args);
        SwingUtilities.invokeLater(() -> new ChatServer(port));
    }
}
