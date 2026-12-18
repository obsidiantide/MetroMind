"use client";
import { Client } from "@stomp/stompjs";
import { useEffect, useState } from "react";
import { WS_URL } from "./api";
import { DEMO, demoSnapshots } from "./demo";
import type { Snapshot } from "./types";

/** Real time between snapshots in the static demo, as the backend's default tick. */
const DEMO_TICK_MS = 500;

/** Subscribes to live snapshots pushed by the backend over STOMP/WebSocket, or replays the recorded ones in the demo. */
export function useSimulation() {
  const [snapshot, setSnapshot] = useState<Snapshot | null>(null);
  const [connected, setConnected] = useState(false);

  useEffect(() => {
    if (DEMO) {
      let timer: ReturnType<typeof setInterval> | undefined;
      let cancelled = false;
      demoSnapshots().then((all) => {
        if (cancelled || all.length === 0) return;
        let i = 0;
        setSnapshot(all[0]);
        setConnected(true);
        timer = setInterval(() => {
          i = (i + 1) % all.length;
          setSnapshot(all[i]);
        }, DEMO_TICK_MS);
      }).catch(() => setConnected(false));
      return () => {
        cancelled = true;
        clearInterval(timer);
      };
    }
    const client = new Client({
      brokerURL: WS_URL,
      reconnectDelay: 2000,
      onConnect: () => {
        setConnected(true);
        client.subscribe("/topic/state", (msg) => setSnapshot(JSON.parse(msg.body)));
      },
      onWebSocketClose: () => setConnected(false),
    });
    client.activate();
    return () => {
      void client.deactivate();
    };
  }, []);

  return { snapshot, connected };
}
