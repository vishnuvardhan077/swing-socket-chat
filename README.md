# SwingSocket Chat

[![Build and Release](https://github.com/vishnuvardhan077/swing-socket-chat/actions/workflows/build.yml/badge.svg)](https://github.com/vishnuvardhan077/swing-socket-chat/actions/workflows/build.yml)
[![Latest Release](https://img.shields.io/github/v/release/vishnuvardhan077/swing-socket-chat)](https://github.com/vishnuvardhan077/swing-socket-chat/releases/latest)

A simple two-way desktop chat application built with **Java Swing** and **TCP Sockets**.

- **Live Browser Preview:** [docs/index.html](docs/index.html) *(enable GitHub Pages from `/docs` to serve it online)*
- **Download Runnable JARs:** [Latest GitHub Release](https://github.com/vishnuvardhan077/swing-socket-chat/releases/latest)

## Features

- Clean Swing GUI with live connection status, timestamps, word wrapping, and auto-scrolling
- Non-blocking socket networking on background threads (keeps the UI responsive)
- Send messages with the **Send** button or by pressing **Enter**
- Graceful disconnect handling using `exit` (case-insensitive) or closing the window
- **Server** automatically waits for a new client after a client disconnects
- **Client** includes a **Reconnect** button if the server isn't running yet or restarts
- Optional custom host and port via command-line arguments (defaults to `127.0.0.1:1201`)

## Requirements

- Java JDK 8 or newer (tested with JDK 24)

## How to Compile

```bash
javac ChatServer.java ChatClient.java
```

## How to Run

Open two terminals in this folder.

**1. Start the server first:**

```bash
java ChatServer
```

Or specify a custom port:

```bash
java ChatServer 5000
```

**2. Start the client:**

```bash
java ChatClient
```

Or specify a custom host and port:

```bash
java ChatClient 127.0.0.1 5000
```

> Type `exit` in either window to end the chat session cleanly.

## Run from Packaged JARs (GitHub Releases / Actions)

Pushing a version tag (e.g. `v1.0.0`) automatically compiles the project with `-Xlint:all -Werror` and publishes runnable JARs via GitHub Actions:

```bash
java -jar SwingSocketChat-Server.jar
java -jar SwingSocketChat-Client.jar
```

## Project Structure

```text
.
├── .github/workflows/build.yml   # CI build & release workflow
├── docs/index.html               # Interactive browser preview (GitHub Pages)
├── ChatServer.java               # Swing TCP chat server
├── ChatClient.java               # Swing TCP chat client
├── .gitignore
└── README.md
```
