package server;

import common.ElectionService;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.Timer;
import java.util.TimerTask;

public class QuizServer extends UnicastRemoteObject implements ElectionService {
    private int nodeId;
    private int currentLeaderId = -1;
    private boolean isCoordinator = false;

    // Config
    private java.util.Properties config;
    private java.util.List<Integer> allNodes = new java.util.ArrayList<>();
    private int myPort = 1099; // Default

    private QuizServiceImpl quizService;
    private Registry registry;

    public QuizServer(int id) throws RemoteException {
        super();
        this.nodeId = id;
        loadConfig();
        this.quizService = new QuizServiceImpl(this);

        System.out.println("Server Node " + params(nodeId) + " started on Port " + myPort);

        startHeartbeat();
    }

    private void loadConfig() {
        config = new java.util.Properties();

        // 1. Load basic properties if exists
        try (java.io.InputStream input = new java.io.FileInputStream("config.properties")) {
            config.load(input);
        } catch (Exception e) {
        }

        // 2. Load peers.txt (The Authority on Cluster Topology)
        allNodes.clear(); // Reset to avoid duplicates
        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader("peers.txt"))) {
            String line;
            int count = 1;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#"))
                    continue;

                // Format: IP:Port
                // We map them to IDs 1, 2, 3, 4 sequentially based on file order
                config.setProperty("node." + count, line);
                allNodes.add(count);

                // Check if this line matches MY port/binding?
                // Actually, Server ID is passed as arg. We just assume line N corresponds to
                // Node N.
                if (count == this.nodeId) {
                    String[] parts = line.split(":");
                    this.myPort = Integer.parseInt(parts[1]);
                    // Also set IP property for later usage
                    config.setProperty("my.ip", parts[0]);
                }
                count++;
            }
            System.out.println("Loaded " + allNodes.size() + " peers from peers.txt");
        } catch (Exception e) {
            System.err.println("Could not load peers.txt. Falling back to legacy config.");
            // Fallback to old logic
            for (String key : config.stringPropertyNames()) {
                if (key.startsWith("node.")) {
                    int nId = Integer.parseInt(key.split("\\.")[1]);
                    allNodes.add(nId);
                    if (nId == this.nodeId) {
                        String[] parts = config.getProperty(key).split(":");
                        this.myPort = Integer.parseInt(parts[1]);
                    }
                }
            }
        }
        java.util.Collections.sort(allNodes);
    }

    private String params(int id) {
        return "[ID:" + id + "]";
    }

    public java.util.List<String> getTopologyStrings() {
        java.util.List<String> list = new java.util.ArrayList<>();
        for (int id : allNodes) {
            String val = config.getProperty("node." + id);
            if (val != null) {
                list.add(val);
            }
        }
        return list;
    }

    // ---------------- Election Service Impl ----------------

    @Override
    public boolean isAlive() throws RemoteException {
        return true;
    }

    @Override
    public int getNodeId() throws RemoteException {
        return nodeId;
    }

    @Override
    public int getCurrentLeaderId() throws RemoteException {
        return currentLeaderId;
    }

    @Override
    public java.util.List<String> getClusterTopology() throws RemoteException {
        return getTopologyStrings();
    }

    @Override
    public void startElection(int senderId) throws RemoteException {
        // If I have a LOWER ID than sender, I take over the election (Priority to Node
        // 1)
        if (this.nodeId < senderId) {
            System.out.println("Received Election msg from " + senderId + ". I have LOWER ID. Taking over.");
            startElectionRoutine();
        }
    }

    @Override
    public void declareCoordinator(int leaderId) throws RemoteException {
        this.currentLeaderId = leaderId;
        this.isCoordinator = (leaderId == this.nodeId);
        System.out.println("NEW COORDINATOR DECLARED: Node " + leaderId);

        if (!isCoordinator) {
            System.out.println("Switching to BACKUP mode. Monitoring Leader...");
            try {
                registry.unbind("QuizService");
                System.out.println(">> Unbound QuizService (Backup Mode).");
            } catch (Exception e) {
                // Ignore if not bound
            }
        }
    }

    // ---------------- Internal Logic ----------------

    private void startElectionRoutine() {
        System.out.println("Starting Election Process...");
        isCoordinator = true; // Assume I win until proven otherwise

        for (int id : allNodes) {
            // Look for anyone with a LOWER ID (higher priority)
            if (id < this.nodeId) {
                try {
                    String targetHost = config.getProperty("node." + id).split(":")[0];
                    int targetPort = Integer.parseInt(config.getProperty("node." + id).split(":")[1]);
                    Registry targetReg = LocateRegistry.getRegistry(targetHost, targetPort);
                    ElectionService node = (ElectionService) targetReg.lookup("Node_" + id);
                    if (node != null) {
                        node.startElection(this.nodeId);
                        isCoordinator = false; // Someone higher is alive
                    }
                } catch (Exception e) {
                    // Node likely down, continue assuming I might win
                }
            }
        }

        if (isCoordinator) {
            becomeLeader();
        }
    }

    private void becomeLeader() {
        try {
            System.out.println("!!! I AM THE NEW LEADER (Coordinator) !!!");
            currentLeaderId = nodeId;
            isCoordinator = true;

            // Announce to other nodes (who have HIGHER IDs)
            for (int id : allNodes) {
                if (id > this.nodeId) {
                    try {
                        String targetHost = config.getProperty("node." + id).split(":")[0];
                        int targetPort = Integer.parseInt(config.getProperty("node." + id).split(":")[1]);
                        Registry targetReg = LocateRegistry.getRegistry(targetHost, targetPort);
                        ElectionService node = (ElectionService) targetReg.lookup("Node_" + id);
                        node.declareCoordinator(this.nodeId);
                    } catch (Exception e) {
                        /* Ignore */ }
                }
            }

            // Bind the main QuizService for clients
            registry.rebind("QuizService", quizService);
            System.out.println(">> QuizService bound to Registry on port " + myPort + ". Ready for Clients.");

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void startHeartbeat() {
        new Timer().schedule(new TimerTask() {
            @Override
            public void run() {
                if (isCoordinator)
                    return;

                if (currentLeaderId != -1) {
                    try {
                        String leaderHost = config.getProperty("node." + currentLeaderId).split(":")[0];
                        int leaderPort = Integer.parseInt(config.getProperty("node." + currentLeaderId).split(":")[1]);
                        Registry leaderReg = LocateRegistry.getRegistry(leaderHost, leaderPort);
                        ElectionService leader = (ElectionService) leaderReg.lookup("Node_" + currentLeaderId);
                        leader.isAlive(); // Ping
                        // System.out.print("."); // Heartbeat log
                    } catch (Exception e) {
                        System.err.println("\nLeader (Node " + currentLeaderId + ") has CRASHED!");
                        currentLeaderId = -1;
                        startElectionRoutine();
                    }
                } else {
                    // No leader known, try election
                    startElectionRoutine();
                }
            }
        }, 1000, 2000); // Check every 2 seconds
    }

    public void start() {
        try {
            // Get or Create Registry (Specific Port)
            try {
                // Fix for external connectivity: Tell RMI to use the actual IP from config
                // READ CONFIG FOR MY IP
                String myKey = "node." + nodeId;
                String myConfigVal = config.getProperty(myKey);
                String publicIp = "127.0.0.1";

                if (myConfigVal != null) {
                    publicIp = myConfigVal.split(":")[0];
                }

                System.setProperty("java.rmi.server.hostname", publicIp);
                System.out.println(">>> FORCING RMI ADVERTISE IP: " + publicIp);
                System.out.println("------------------------------------------------");
                System.out.println(">> CLIENTS SHOULD CONNECT TO IP: " + publicIp);
                System.out.println("------------------------------------------------");

                // Try to create registry on MY port
                try {
                    registry = LocateRegistry.createRegistry(myPort);
                    System.out.println("Created RMI Registry on port " + myPort);
                } catch (Exception e) {
                    registry = LocateRegistry.getRegistry(myPort); // Already exists?
                    System.out.println("Connected to local RMI Registry on port " + myPort);
                }
            } catch (Exception e) {
                e.printStackTrace();
            }

            // Register Self for Election
            registry.rebind("Node_" + nodeId, this);
            System.out.println("Registered as 'Node_" + nodeId + "'");

            // Start Election now that Registry is ready
            startElectionRoutine();

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void broadcastReplication(int studentId, int score) {
        new Thread(() -> {
            System.out.println("Broadcasting replication to " + (allNodes.size() - 1) + " nodes...");
            for (int id : allNodes) {
                if (id == this.nodeId)
                    continue; // Skip self

                try {
                    String targetHost = config.getProperty("node." + id).split(":")[0];
                    int targetPort = Integer.parseInt(config.getProperty("node." + id).split(":")[1]);
                    Registry targetReg = LocateRegistry.getRegistry(targetHost, targetPort);
                    // Replication is part of QuizService, so look that up?
                    // Actually, QuizService is bound to "QuizService".
                    // But if we have multiple servers on same host, we rely on the port.
                    // Let's assume on a different port, "QuizService" is the correct name.
                    common.QuizService qs = (common.QuizService) targetReg.lookup("QuizService");
                    qs.replicateSubmission(studentId, score);
                    System.out.println("-> Replicated to Node " + id);
                } catch (Exception e) {
                    // System.err.println("Failed to replicate to Node " + id);
                }
            }
        }).start();
    }

    public static void main(String[] args) {
        int id = 1;
        if (args.length > 0) {
            String cleanArg = args[0].replaceAll("[^0-9]", "");
            if (!cleanArg.isEmpty()) {
                id = Integer.parseInt(cleanArg);
            }
        }

        // --- CRITICAL FIX: Set RMI Hostname BEFORE starting server ---
        try {
            java.util.Properties tempConfig = new java.util.Properties();
            try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader("peers.txt"))) {
                String line;
                int count = 1;
                while ((line = br.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#"))
                        continue;
                    if (count == id) {
                        String publicIp = line.split(":")[0];
                        System.setProperty("java.rmi.server.hostname", publicIp);
                        System.out.println(">>> RMI HOSTNAME SET TO: " + publicIp);
                        break;
                    }
                    count++;
                }
            }
        } catch (Exception e) {
            System.err.println("Note: Could not pre-set RMI hostname from peers.txt");
        }
        // -------------------------------------------------------------

        try {
            new QuizServer(id).start();
        } catch (RemoteException e) {
            e.printStackTrace();
        }
    }
}
