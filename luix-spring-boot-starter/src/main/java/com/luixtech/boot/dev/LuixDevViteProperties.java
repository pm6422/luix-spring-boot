package com.luixtech.boot.dev;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Configuration properties for automatic Vite frontend dev server management in the {@code dev} profile.
 */
@ConfigurationProperties(prefix = "luix.dev.vite")
public class LuixDevViteProperties {

    /**
     * Enables automatic Vite dev server startup when running under the {@code dev} profile.
     */
    private boolean enabled = false;

    /**
     * Directory containing the frontend {@code package.json} (relative to working directory or absolute).
     */
    private String dir = "ui";

    /**
     * Port used by Vite dev server; probed before launching to prevent duplicate instances.
     */
    private int port = 5173;

    /**
     * Command executed inside {@link #dir} to start the frontend dev server.
     */
    private List<String> command = new ArrayList<>(List.of("npm", "run", "dev"));

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDir() {
        return dir;
    }

    public void setDir(String dir) {
        this.dir = dir;
    }

    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public List<String> getCommand() {
        return command;
    }

    public void setCommand(List<String> command) {
        this.command = command != null && !command.isEmpty()
                ? new ArrayList<>(command)
                : new ArrayList<>(List.of("npm", "run", "dev"));
    }
}
