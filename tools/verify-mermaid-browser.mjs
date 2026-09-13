#!/usr/bin/env node

import { spawn } from "node:child_process";
import { mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { basename, join, resolve } from "node:path";
import { pathToFileURL } from "node:url";

const PAGE_CONTRACTS = {
  "benchmarking/index.html": {
    labels: [
      "Read all three evidence streams",
      "Reference agreement Pairwise quality metrics Same-resource agreement",
      "Held-out generalization Five-split exactness Within-resource transfer",
      "Runtime timing JMH time and interval Campaign-specific evidence",
      "Interpret together Never collapse into one score",
    ],
    arrows: 6,
    directedEdges: [
      ["START", "REF"],
      ["START", "GEN"],
      ["START", "RUN"],
      ["REF", "BOUNDARY"],
      ["GEN", "BOUNDARY"],
      ["RUN", "BOUNDARY"],
    ],
    edges: 6,
  },
  "programmatic-querying-and-ambiguity/index.html": {
    labels: [
      "root",
      "s",
      "accepting -s node general command",
      "e ... k",
      "exact kubernetes node specific command",
      "FIRST",
      "stops at",
      "LAST",
      "descends to",
      "ALL",
      "emits first",
      "then",
    ],
    arrows: 6,
    edges: 6,
  },
  "python/customization/index.html": {
    labels: [
      "root",
      "s",
      "accepting -s node general rule: remove s",
      "e ... k",
      "exact kubernetes node custom rule: kube",
      "lookup=first",
      "stops at",
      "lookup=last",
      "continues to",
      "lookup=all",
      "returns",
      "then fallback",
    ],
    arrows: 6,
    edges: 6,
  },
  "why-radixor-is-different/index.html": {
    labels: [
      "Lexical evidence: grouped forms",
      "Form-to-root transformations",
      "Patch commands: stored values, not final stems",
      "Mutable trie: ranked construction evidence",
      "Reduced trie: equivalent behavior",
      "Compiled trie: immutable runtime structure",
    ],
    arrows: 5,
    edges: 5,
  },
  "architecture/index.html": {
    labels: [
      "Lexical evidence: grouped forms",
      "Form-to-root transformations",
      "Patch commands: stored values, not final stems",
      "Mutable trie: ranked construction evidence",
      "Reduced trie: equivalent behavior",
      "Compiled trie: immutable runtime structure",
    ],
    arrows: 5,
    edges: 5,
  },
  "benchmarks/reference/linguistic-quality/index.html": {
    labels: [
      "Form u",
      "Form v",
      "Form w",
      "Group A",
      "Group B",
      "member of",
      "gold-positive: shared Group A",
      "gold-negative: disjoint memberships",
    ],
    arrows: 4,
    edges: 6,
  },
  "architecture-and-reduction/index.html": {
    labels: [
      "Preparation lane",
      "Runtime lane",
      "Lexical families: forms and roots",
      "Ranked patch commands: stored commands, not stems",
      "Mutable trie: frequency evidence",
      "Contraction changes coverage; semantic reduction merges equivalent behavior",
      "Immutable runtime structure",
      "Version 7 artifact: persisted format, not shared memory layout",
      "Original token",
      "Lookup specificity-ranked candidates",
      "Select command",
      "Apply selected command to original token",
      "optional persistence",
      "direct in-memory handoff",
      "load in any supported runtime",
      "unchanged source for command application",
    ],
    arrows: 11,
    edges: 11,
  },
  "data-formats/index.html": {
    labels: [
      "Text dictionary .tsv, .txt, or .gz",
      "Supported compilers Java API or CLI Python (PyO3) compile()",
      "Compiled version 7 trie .rxc or .radixor.gz",
      "Supported loaders Java runtime Python (PyO3) runtime Python-C runtime",
      "Shared persisted format distinct in-memory layouts",
    ],
    arrows: 4,
    edges: 4,
  },
};

const PAGE_PATHS = Object.keys(PAGE_CONTRACTS);

const VIEWPORTS = [
  { name: "desktop", width: 1440, height: 1000 },
  { name: "mobile", width: 390, height: 844 },
];

function parseArguments(argumentsList) {
  const options = {
    chromium: "chromium-browser",
    output: resolve("build/mermaid-smoke"),
    site: resolve("build/mkdocs-site"),
    websocketUrl: undefined,
  };
  for (let index = 0; index < argumentsList.length; index += 1) {
    const argument = argumentsList[index];
    const value = argumentsList[index + 1];
    if (argument === "--chromium" && value) {
      options.chromium = value;
      index += 1;
    } else if (argument === "--output" && value) {
      options.output = resolve(value);
      index += 1;
    } else if (argument === "--site" && value) {
      options.site = resolve(value);
      index += 1;
    } else if (argument === "--websocket-url" && value) {
      options.websocketUrl = value;
      index += 1;
    } else {
      throw new Error(`Unknown or incomplete argument: ${argument}`);
    }
  }
  return options;
}

function delay(milliseconds) {
  return new Promise((resolvePromise) => setTimeout(resolvePromise, milliseconds));
}

class DevToolsConnection {
  constructor(socket) {
    this.socket = socket;
    this.nextIdentifier = 1;
    this.pending = new Map();
    this.listeners = [];
    socket.addEventListener("message", (event) => this.onMessage(event));
  }

  onMessage(event) {
    const message = JSON.parse(event.data);
    if (message.id !== undefined) {
      const pendingCall = this.pending.get(message.id);
      if (!pendingCall) {
        return;
      }
      this.pending.delete(message.id);
      if (message.error) {
        pendingCall.reject(new Error(`${pendingCall.method}: ${message.error.message}`));
      } else {
        pendingCall.resolve(message.result ?? {});
      }
      return;
    }
    for (const listener of this.listeners) {
      listener(message);
    }
  }

  send(method, params = {}, sessionId = undefined) {
    const identifier = this.nextIdentifier;
    this.nextIdentifier += 1;
    const payload = { id: identifier, method, params };
    if (sessionId !== undefined) {
      payload.sessionId = sessionId;
    }
    return new Promise((resolvePromise, rejectPromise) => {
      this.pending.set(identifier, {
        method,
        reject: rejectPromise,
        resolve: resolvePromise,
      });
      this.socket.send(JSON.stringify(payload));
    });
  }

  close() {
    this.socket.close();
  }
}

async function launchChromium(executable, profileDirectory) {
  const process = spawn(
    executable,
    [
      "--headless",
      "--disable-gpu",
      "--no-sandbox",
      "--hide-scrollbars",
      "--remote-debugging-port=0",
      `--user-data-dir=${profileDirectory}`,
      "about:blank",
    ],
    { stdio: ["ignore", "ignore", "pipe"] },
  );

  let diagnostics = "";
  let websocketUrl;
  process.stderr.setEncoding("utf8");
  process.stderr.on("data", (chunk) => {
    diagnostics += chunk;
    const match = diagnostics.match(/DevTools listening on (ws:\/\/\S+)/);
    if (match) {
      websocketUrl = match[1];
    }
  });

  for (let attempt = 0; attempt < 100 && !websocketUrl; attempt += 1) {
    if (process.exitCode !== null) {
      throw new Error(`Chromium exited before DevTools started:\n${diagnostics}`);
    }
    await delay(100);
  }
  if (!websocketUrl) {
    process.kill("SIGTERM");
    throw new Error(`Timed out waiting for Chromium DevTools:\n${diagnostics}`);
  }
  return { process, websocketUrl };
}

async function connectDevTools(websocketUrl) {
  const socket = new WebSocket(websocketUrl);
  await new Promise((resolvePromise, rejectPromise) => {
    socket.addEventListener("open", resolvePromise, { once: true });
    socket.addEventListener("error", rejectPromise, { once: true });
  });
  return new DevToolsConnection(socket);
}

function runtimeValue(evaluation) {
  if (evaluation.exceptionDetails) {
    throw new Error(evaluation.exceptionDetails.text ?? "Browser evaluation failed");
  }
  return evaluation.result?.value;
}

async function evaluate(connection, sessionId, expression, awaitPromise = false) {
  const evaluation = await connection.send(
    "Runtime.evaluate",
    {
      awaitPromise,
      expression,
      returnByValue: true,
      userGesture: true,
    },
    sessionId,
  );
  return runtimeValue(evaluation);
}

async function waitForMermaid(connection, sessionId) {
  const result = await evaluate(
    connection,
    sessionId,
    `new Promise((resolve) => {
      const deadline = Date.now() + 15000;
      const check = () => {
        const diagrams = Array.from(document.querySelectorAll(".mermaid"));
        if (document.readyState === "complete" && diagrams.length === 1 &&
            diagrams.every((diagram) => diagram.querySelector("svg"))) {
          resolve({ ok: true });
        } else if (Date.now() >= deadline) {
          resolve({
            ok: false,
            readyState: document.readyState,
            diagrams: diagrams.length,
            svgs: diagrams.filter((diagram) => diagram.querySelector("svg")).length,
            body: document.body?.innerText.slice(0, 500),
          });
        } else {
          setTimeout(check, 50);
        }
      };
      check();
    })`,
    true,
  );
  if (!result.ok) {
    throw new Error(`Mermaid did not render: ${JSON.stringify(result)}`);
  }
}

async function inspectDiagram(connection, sessionId, requireFit, contract) {
  return evaluate(
    connection,
    sessionId,
    `(() => {
      const container = document.querySelector(".mermaid");
      const svg = container?.querySelector("svg");
      if (!container || !svg) {
        return { failures: ["missing Mermaid container or rendered SVG"] };
      }
      const failures = [];
      const viewBox = svg.viewBox.baseVal;
      if (!(viewBox.width > 0 && viewBox.height > 0)) {
        failures.push("rendered SVG has an empty viewBox");
      }

      const textElements = Array.from(svg.querySelectorAll("text"));
      const visibleLabels = textElements.filter((element) => element.textContent.trim());
      if (visibleLabels.length === 0) {
        failures.push("rendered SVG has no visible text labels");
      }
      const undersizedLabels = visibleLabels.filter((element) => {
        const size = Number.parseFloat(getComputedStyle(element).fontSize);
        return !Number.isFinite(size) || size < 14;
      });
      if (undersizedLabels.length > 0) {
        failures.push(
          undersizedLabels.length + " visible labels are smaller than 14 CSS px",
        );
      }

      const tolerance = 8;
      const geometryElements = Array.from(
        svg.querySelectorAll("g.node, g.edgeLabel, path.flowchart-link"),
      );
      const outside = geometryElements.filter((element) => {
        const box = element.getBBox();
        return box.x < viewBox.x - tolerance || box.y < viewBox.y - tolerance ||
          box.x + box.width > viewBox.x + viewBox.width + tolerance ||
          box.y + box.height > viewBox.y + viewBox.height + tolerance;
      });
      if (outside.length > 0) {
        failures.push(outside.length + " labels or edge paths exceed the SVG viewBox");
      }

      const normalizeLabel = (value) => value.normalize("NFKC").toLowerCase()
        .replace(/\s+/g, "");
      const labelContainers = Array.from(
        svg.querySelectorAll("g.node, g.edgeLabel, g.cluster-label"),
      );
      const actualLabelSet = [...new Set(
        labelContainers.map((element) => normalizeLabel(element.textContent)).filter(Boolean),
      )].sort();
      const expectedLabelSet = [...new Set(
        ${JSON.stringify(contract.labels)}.map(normalizeLabel),
      )].sort();
      const missingLabels = expectedLabelSet.filter((label) => !actualLabelSet.includes(label));
      const unexpectedLabels = actualLabelSet.filter(
        (label) => !expectedLabelSet.includes(label),
      );
      if (missingLabels.length > 0 || unexpectedLabels.length > 0) {
        failures.push(
          "label contract mismatch: missing=" + JSON.stringify(missingLabels) +
          "; unexpected=" + JSON.stringify(unexpectedLabels),
        );
      }

      const markers = svg.querySelectorAll("defs marker").length;
      const edgePaths = Array.from(svg.querySelectorAll("path.flowchart-link"));
      const arrowPaths = edgePaths.filter(
        (path) => path.getAttribute("marker-end") ||
          (getComputedStyle(path).markerEnd && getComputedStyle(path).markerEnd !== "none"),
      ).length;
      if (markers === 0 || arrowPaths === 0) {
        failures.push("rendered flowchart has no active arrow marker");
      }
      if (edgePaths.length !== ${contract.edges}) {
        failures.push(
          "edge contract mismatch: expected ${contract.edges}, rendered " + edgePaths.length,
        );
      }
      if (arrowPaths !== ${contract.arrows}) {
        failures.push(
          "arrow contract mismatch: expected ${contract.arrows}, rendered " + arrowPaths,
        );
      }
      const edgeIdentifiers = edgePaths.map(
        (path) => path.getAttribute("data-id") ?? path.id ?? "",
      );
      const expectedDirectedEdges = ${JSON.stringify(contract.directedEdges ?? [])};
      const missingDirectedEdges = expectedDirectedEdges.filter(([source, target]) =>
        !edgeIdentifiers.some((identifier) =>
          identifier.startsWith("L_" + source + "_" + target + "_"),
        ),
      );
      if (missingDirectedEdges.length > 0) {
        failures.push(
          "directed edge contract mismatch: missing=" +
            JSON.stringify(missingDirectedEdges),
        );
      }

      const labelledBy = (svg.getAttribute("aria-labelledby") ?? "")
        .split(/\s+/)
        .filter(Boolean);
      if (svg.getAttribute("role") !== "graphics-document" || labelledBy.length < 2 ||
          labelledBy.some((identifier) => !document.getElementById(identifier))) {
        failures.push("rendered SVG lacks valid title/description accessibility references");
      }

      const overflowStyle = getComputedStyle(container).overflowX;
      const hasNaturalOverflow = container.scrollWidth > container.clientWidth + 1;
      if (${requireFit} && hasNaturalOverflow) {
        failures.push("390px layout requires horizontal scrolling");
      }

      container.scrollIntoView({ block: "center", inline: "start" });
      const rectangle = svg.getBoundingClientRect();
      return {
        failures,
        labels: actualLabelSet,
        markerCount: markers,
        edgePathCount: edgePaths.length,
        arrowPathCount: arrowPaths,
        overflowStyle,
        scrollWidth: container.scrollWidth,
        clientWidth: container.clientWidth,
        screenshot: {
          x: Math.max(0, rectangle.left + window.scrollX),
          y: Math.max(0, rectangle.top + window.scrollY),
          width: Math.max(1, rectangle.width),
          height: Math.max(1, rectangle.height),
        },
        title: svg.querySelector("title")?.textContent.trim() ?? "",
        viewBox: { width: viewBox.width, height: viewBox.height },
      };
    })()`,
  );
}

function screenshotName(pagePath, viewportName) {
  const slug = pagePath.replace(/\/index\.html$/, "").replaceAll("/", "-");
  return `${slug || basename(pagePath, ".html")}-${viewportName}.png`;
}

async function run() {
  const options = parseArguments(process.argv.slice(2));
  await mkdir(options.output, { recursive: true });
  const temporaryDirectory = resolve("build/tmp");
  await mkdir(temporaryDirectory, { recursive: true });
  const profileDirectory = await mkdtemp(join(temporaryDirectory, "radixor-mermaid-"));
  const chromium = options.websocketUrl
    ? undefined
    : await launchChromium(options.chromium, profileDirectory);
  let connection;
  try {
    connection = await connectDevTools(options.websocketUrl ?? chromium.websocketUrl);
    const targets = await connection.send("Target.getTargets");
    const pageTarget = targets.targetInfos.find((target) => target.type === "page");
    if (!pageTarget) {
      throw new Error("Chromium did not expose a page target");
    }
    const attachment = await connection.send("Target.attachToTarget", {
      flatten: true,
      targetId: pageTarget.targetId,
    });
    const sessionId = attachment.sessionId;
    await connection.send("Page.enable", {}, sessionId);
    await connection.send("Runtime.enable", {}, sessionId);
    await connection.send("Log.enable", {}, sessionId);

    const browserErrors = [];
    connection.listeners.push((message) => {
      if (message.sessionId !== sessionId) {
        return;
      }
      if (message.method === "Runtime.exceptionThrown") {
        browserErrors.push(message.params.exceptionDetails.text);
      } else if (
        message.method === "Runtime.consoleAPICalled" &&
        ["error", "assert"].includes(message.params.type)
      ) {
        browserErrors.push(`console.${message.params.type}`);
      } else if (
        message.method === "Log.entryAdded" &&
        message.params.entry.level === "error"
      ) {
        browserErrors.push(message.params.entry.text);
      }
    });

    let checked = 0;
    for (const viewport of VIEWPORTS) {
      await connection.send(
        "Emulation.setDeviceMetricsOverride",
        {
          deviceScaleFactor: 1,
          height: viewport.height,
          mobile: false,
          width: viewport.width,
        },
        sessionId,
      );
      for (const pagePath of PAGE_PATHS) {
        browserErrors.length = 0;
        const pageUrl = pathToFileURL(join(options.site, pagePath)).href;
        const navigation = await connection.send("Page.navigate", { url: pageUrl }, sessionId);
        if (navigation.errorText) {
          throw new Error(`${pagePath}: navigation failed: ${navigation.errorText}`);
        }
        try {
          await waitForMermaid(connection, sessionId);
        } catch (error) {
          if (browserErrors.length > 0) {
            throw new Error(`${error.message}; browser errors: ${browserErrors.join("; ")}`);
          }
          throw error;
        }
        const inspection = await inspectDiagram(
          connection,
          sessionId,
          viewport.name === "mobile",
          PAGE_CONTRACTS[pagePath],
        );
        if (browserErrors.length > 0) {
          inspection.failures.push(`browser errors: ${browserErrors.join("; ")}`);
        }
        if (inspection.failures.length > 0) {
          throw new Error(
            `${pagePath} (${viewport.name}): ${inspection.failures.join("; ")}`,
          );
        }
        const screenshot = await connection.send(
          "Page.captureScreenshot",
          {
            captureBeyondViewport: true,
            clip: { ...inspection.screenshot, scale: 1 },
            format: "png",
          },
          sessionId,
        );
        await writeFile(
          join(options.output, screenshotName(pagePath, viewport.name)),
          Buffer.from(screenshot.data, "base64"),
        );
        checked += 1;
        process.stdout.write(
          `PASS ${viewport.name} ${pagePath}: ${inspection.title}; ` +
            `${inspection.edgePathCount} edges/${inspection.arrowPathCount} arrows; ` +
            `${inspection.clientWidth}/${inspection.scrollWidth}px client/scroll\n`,
        );
      }
    }
    process.stdout.write(
      `Verified ${checked} rendered Mermaid diagrams across ` +
        `${PAGE_PATHS.length} pages and ${VIEWPORTS.length} viewports.\n`,
    );
  } finally {
    connection?.close();
    chromium?.process.kill("SIGTERM");
    await rm(profileDirectory, { force: true, recursive: true });
  }
}

await run();
