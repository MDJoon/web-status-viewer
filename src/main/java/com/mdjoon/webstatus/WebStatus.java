package com.mdjoon.webstatus;

import com.sun.net.httpserver.HttpServer;
import net.fabricmc.api.ClientModInitializer;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedList;
import java.util.List;
import java.util.stream.Collectors;

public class WebStatus implements ClientModInitializer {
	private static MinecraftServer server;
	private static HttpServer httpServer;

	private static final String ip;
	static {
		try {
			ip = InetAddress.getLocalHost().getHostAddress();
		} catch (UnknownHostException e) {
			throw new RuntimeException(e);
		}
	}
	private static final Integer port = 3030;

	private static final List<String> chatLog = new LinkedList<>();
	private static final int MAX_LOG = 50;
	private boolean isServerActivated = false;

	@Override
	public void onInitializeClient() {
		ServerLifecycleEvents.SERVER_STARTED.register(s -> server = s);

		ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> {
			addLog(message.decoratedContent().getString());
		});

		ServerMessageEvents.GAME_MESSAGE.register((server, message, overlay) -> {
			addLog(message.getString());
		});

		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, env) -> {
			dispatcher.register(Commands.literal("webstatus")
					.then(Commands.literal("on")
							.executes(ctx -> {
								if(!isServerActivated) {
									startWebServer();
									ctx.getSource().sendSuccess(
											() -> Component.literal("Server is started at " + ip + ":" + port), true);
								} else {
									ctx.getSource().sendSuccess(
											() -> Component.literal("Server is already activated"), true);
								}
								return 1;
							}))
					.then(Commands.literal("off")
							.executes(ctx -> {
								if(isServerActivated) {
									stopWebServer();
									ctx.getSource().sendSuccess(
											() -> Component.literal("Server is closed"), true);
								} else {
									ctx.getSource().sendSuccess(
											() -> Component.literal("Server is not activated"), true);
								}
								return 1;
							}))
			);
		});
		ServerLifecycleEvents.SERVER_STOPPING.register(_ -> {
			stopWebServer();
		});
	}

	private static void addLog(String msg) {
		if (msg == null || msg.isBlank()) return;
		synchronized (chatLog) {
			chatLog.add(msg);
			if (chatLog.size() > MAX_LOG) {
				chatLog.removeFirst();
			}
		}
	}

	private void startWebServer() {
		if (httpServer != null) return;

		new Thread(() -> {
			try {
				httpServer = HttpServer.create(
						new InetSocketAddress("0.0.0.0", port), 0);

				httpServer.createContext("/", e -> {
					InputStream is = getClass().getClassLoader()
							.getResourceAsStream("web/index.html");
					if (is == null) {
						e.sendResponseHeaders(404, -1);
						return;
					}
					byte[] data = is.readAllBytes();
					e.getResponseHeaders().add("Content-Type", "text/html; charset=UTF-8");
					e.sendResponseHeaders(200, data.length);
					e.getResponseBody().write(data);
					e.close();
				});

				httpServer.createContext("/api/player", e -> {
					ServerPlayer p = server.getPlayerList()
							.getPlayers().stream().findFirst().orElse(null);

					String json;
					if (p == null) {
						json = "{\"online\":false}";
					} else {
						int ticks = p.getStats()
								.getValue(Stats.CUSTOM.get(Stats.PLAY_TIME));
						long sec = ticks / 20;

						json = String.format("""
                        {
                          "online": true,
                          "name": "%s",
                          "hp": %.1f,
                          "maxHp": %.1f,
                          "level": %d,
                          "playtime": %d,
                          "hunger": %d
                        }
                        """,
								p.getName().getString(),
								p.getHealth(),
								p.getMaxHealth(),
								p.experienceLevel,
								sec,
								p.getFoodData().getFoodLevel()
						);
					}

					byte[] b = json.getBytes(StandardCharsets.UTF_8);
					e.getResponseHeaders().add("Content-Type", "application/json");
					e.sendResponseHeaders(200, b.length);
					e.getResponseBody().write(b);
					e.close();
				});

				httpServer.createContext("/api/chat", e -> {
					String json;
					synchronized (chatLog) {
						json = chatLog.stream()
								.map(s -> "\"" + s.replace("\"", "\\\"") + "\"")
								.collect(Collectors.joining(",", "[", "]"));
					}
					byte[] b = json.getBytes(StandardCharsets.UTF_8);
					e.getResponseHeaders().add("Content-Type", "application/json");
					e.sendResponseHeaders(200, b.length);
					e.getResponseBody().write(b);
					e.close();
				});

				httpServer.start();
				System.out.println("[WebStatus] HTTP ON");

			} catch (Exception ex) {
				ex.printStackTrace();
				httpServer = null;
			}
		}, "WebStatus-HTTP").start();
		isServerActivated = true;
	}

	private void stopWebServer() {
		if (httpServer != null) {
			httpServer.stop(0);
			httpServer = null;
			System.out.println("[WebStatus] HTTP OFF");
		}
		isServerActivated = false;
	}
}