"use strict";
const $ = id => document.getElementById(id);
const clone = value => JSON.parse(JSON.stringify(value));
const token = document.querySelector('meta[name="studio-token"]').content;
const defaultTheme = () => ({
    name: "Calm · Zuhause",
    backgroundType: "gradient",
    colors: ["#101823", "#24483e"],
    angle: 135,
    background: "#101823",
    accent: "#8ce0cb",
    motion: true,
    media: "",
    widgets: [{
        id: "clock",
        kind: "clock",
        text: "",
        x: 5,
        y: 12,
        width: 43,
        height: 35,
        size: 78,
        color: "#ffffff",
        radius: 24,
        background: "#152131",
        action: ""
    }, {
        id: "date",
        kind: "date",
        text: "",
        x: 5,
        y: 50,
        width: 43,
        height: 16,
        size: 22,
        color: "#b1bdcb",
        radius: 20,
        background: "#152131",
        action: ""
    }, {
        id: "weather",
        kind: "weather",
        text: "",
        x: 55,
        y: 12,
        width: 39,
        height: 25,
        size: 32,
        color: "#e9f9f2",
        radius: 24,
        background: "#203e38",
        action: ""
    }, {
        id: "music",
        kind: "music",
        text: "",
        x: 55,
        y: 42,
        width: 39,
        height: 32,
        size: 23,
        color: "#ffffff",
        radius: 24,
        background: "#1d2738",
        action: ""
    }]
});
let project = {
    version: 1,
    theme: defaultTheme(),
    routines: [],
    skills: [],
    assets: {}
};
let selectedWidget = null;
let selectedRoutine = null;
let selectedSkill = null;
let snapshot = null;
let devices = [];
let toastTimer;
let portrait = false;
let drag = null;

async function api(operation, value = {}) {
    const response = await fetch("/api/" + operation, {
        method: "POST",
        headers: {
            "Content-Type": "application/json",
            "X-Studio-Token": token
        },
        body: JSON.stringify({
            device: $("device").value,
            ...value
        })
    });
    const data = await response.json();
    if (!response.ok || data?.error) throw new Error(data.error || "Anfrage fehlgeschlagen.");
    return data;
}

function toast(text, error = false) {
    clearTimeout(toastTimer);
    $("toast").textContent = text;
    $("toast").classList.toggle("error", error);
    $("toast").style.display = "block";
    toastTimer = setTimeout(() => $("toast").style.display = "none", error ? 10000 : 4500);
}

function button(id, fn) {
    $(id).addEventListener("click", async event => {
        if ($(id).disabled) return;
        $(id).disabled = true;
        try {
            await fn(event);
        } catch (error) {
            toast(error.message, true);
        } finally {
            $(id).disabled = false;
        }
    });
}

function node(tag, text, className) {
    const element = document.createElement(tag);
    if (text !== undefined) element.textContent = text;
    if (className) element.className = className;
    return element;
}

function option(value, text) {
    const element = node("option", text);
    element.value = value;
    return element;
}
async function saveProject() {
    await api("project-save", {
        project
    });
}

function page(name) {
    document.querySelectorAll(".page").forEach(element => element.hidden = element.id !== (name === "device" ? "device-page" : name));
    document.querySelectorAll("#nav button").forEach(element => element.classList.toggle("active", element.dataset.page === name));
    $("page-title").textContent = {
        themes: "Theme-Editor",
        routines: "Routinen",
        workspace: "Räume & Aufträge",
        skills: "Eigene Skills",
        device: "Gerät & Dateien"
    } [name];
    $("eyebrow").textContent = {
        themes: "DEIN RAUM. DEIN DESIGN.",
        routines: "EIN SATZ. DEIN ABLAUF.",
        workspace: "",
        skills: "DEINE IDEEN FÜR AETHER.",
        device: "ALLES AN EINEM ORT."
    } [name];
}
document.querySelectorAll("#nav button").forEach(element => element.onclick = () => page(element.dataset.page));

function renderCanvas() {
    const canvas = $("canvas");
    canvas.replaceChildren();
    canvas.style.background = project.theme.backgroundType === "gradient" ?
        "linear-gradient(" + project.theme.angle + "deg," + project.theme.colors.join(",") + ")" :
        project.theme.background;
    canvas.style.setProperty("--theme-accent", project.theme.accent);
    $("canvas-wrap").style.aspectRatio = portrait ? "720/1600" : "1600/720";
    $("dimensions").textContent = portrait ? "720 × 1600" : "1600 × 720";
    if (["image", "video"].includes(project.theme.backgroundType) && project.theme.media && project.assets[project.theme.media]) {
        const asset = project.assets[project.theme.media];
        const background = node(asset.extension === "mp4" ? "video" : "img");
        background.className = "wallpaper";
        background.src = asset.data;
        if (background.tagName === "VIDEO") {
            background.autoplay = true;
            background.loop = true;
            background.muted = true;
            background.playsInline = true;
        }
        canvas.append(background);
    } else if (project.theme.motion && project.theme.backgroundType === "gradient") canvas.append(node("div", undefined, "ambient"));
    for (const widget of project.theme.widgets) {
        const element = node("div", widgetText(widget), "widget" + (selectedWidget === widget.id ? " active" : ""));
        element.dataset.widget = widget.id;
        element.tabIndex = 0;
        element.setAttribute("role", "button");
        element.setAttribute("aria-label", widget.kind + " auswählen");
        Object.assign(element.style, {
            left: widget.x + "%",
            top: widget.y + "%",
            width: widget.width + "%",
            height: widget.height + "%",
            borderRadius: widget.radius + "px",
            background: widget.background + "db",
            color: widget.color,
            fontSize: Math.max(9, widget.size * canvas.getBoundingClientRect().width / 1200) + "px"
        });
        element.onpointerdown = event => {
            if (event.button !== 0) return;
            selectedWidget = widget.id;
            const rect = canvas.getBoundingClientRect();
            drag = {
                id: widget.id,
                startX: event.clientX,
                startY: event.clientY,
                x: widget.x,
                y: widget.y,
                rect
            };
            element.setPointerCapture(event.pointerId);
            canvas.querySelectorAll(".widget").forEach(item => item.classList.toggle("active", item === element));
            renderProperties();
        };
        element.onpointermove = event => {
            if (!drag || drag.id !== widget.id) return;
            widget.x = Math.round(Math.max(0, Math.min(100 - widget.width, drag.x + (event.clientX - drag.startX) / drag.rect.width * 100)) * 10) / 10;
            widget.y = Math.round(Math.max(0, Math.min(100 - widget.height, drag.y + (event.clientY - drag.startY) / drag.rect.height * 100)) * 10) / 10;
            element.style.left = widget.x + "%";
            element.style.top = widget.y + "%";
        };
        element.onpointerup = () => {
            drag = null;
            renderProperties();
        };
        element.onpointercancel = () => {
            drag = null;
        };
        element.onkeydown = event => {
            if (["Enter", " "].includes(event.key)) {
                selectedWidget = widget.id;
                renderCanvas();
                renderProperties();
                event.preventDefault();
            }
        };
        canvas.append(element);
    }
}

function widgetText(widget) {
    const date = new Date();
    if (widget.kind === "timers") return (snapshot?.remote?.timers || []).map(timer => {
        const left = Math.max(0, Math.floor((timer.endsAtMs - Date.now()) / 1000));
        return (timer.label || "Timer") + " · " + Math.floor(left / 60) + ":" + String(left % 60).padStart(2, "0");
    }).join("\n") || "Keine Timer aktiv";
    if (widget.kind === "shopping") return (snapshot?.remote?.shopping || []).filter(item => !item.done).map(item => item.text).join("\n") || "Einkaufsliste";
    if (widget.kind === "clock") return date.toLocaleTimeString("de-DE", {
        hour: "2-digit",
        minute: "2-digit"
    });
    if (widget.kind === "date") return date.toLocaleDateString("de-DE", {
        weekday: "long",
        day: "numeric",
        month: "long"
    });
    if (widget.kind === "weather") return `Wetter
Live-Daten auf Home`;
    if (widget.kind === "music") return snapshot?.remote?.media?.title || `Musik
Live-Wiedergabe auf Home`;
    return widget.text;
}

function field(parent, label, value, type, change, min, max) {
    const wrapper = node("label", label);
    const input = node("input");
    input.type = type;
    input.value = value;
    if (min !== undefined) input.min = min;
    if (max !== undefined) input.max = max;
    input.onchange = () => change(type === "number" ? Number(input.value) : input.value);
    wrapper.append(input);
    parent.append(wrapper);
}

function renderProperties() {
    const panel = $("properties");
    panel.replaceChildren();
    const widget = project.theme.widgets.find(item => item.id === selectedWidget);
    if (!widget) {
        panel.append(node("p", "Wähle ein Element in der Vorschau.", "hint"));
        return;
    }
    field(panel, "Text", widget.text, "text", value => {
        widget.text = value.slice(0, 240);
        renderCanvas();
    });
    const numbers = node("div", undefined, "numbers");
    panel.append(numbers);
    for (const [key, label, min, max] of [
            ["x", "X · %", 0, 95],
            ["y", "Y · %", 0, 95],
            ["width", "Breite · %", 5, 100],
            ["height", "Höhe · %", 5, 100],
            ["size", "Schriftgröße", 12, 100],
            ["radius", "Rundung", 0, 80]
        ]) {
        field(numbers, label, widget[key], "number", value => {
            widget[key] = Math.max(min, Math.min(max, Number.isFinite(value) ? value : min));
            widget.x = Math.min(widget.x, 100 - widget.width);
            widget.y = Math.min(widget.y, 100 - widget.height);
            renderCanvas();
            renderProperties();
        }, min, max);
    }
    field(panel, "Textfarbe", widget.color, "color", value => {
        widget.color = value;
        renderCanvas();
    });
    field(panel, "Kartenfarbe", widget.background, "color", value => {
        widget.background = value;
        renderCanvas();
    });
    field(panel, "Befehl beim Antippen", widget.action, "text", value => widget.action = value.slice(0, 240));
    const remove = node("button", "Element entfernen", "danger");
    remove.onclick = () => {
        project.theme.widgets = project.theme.widgets.filter(item => item.id !== widget.id);
        selectedWidget = null;
        renderCanvas();
        renderProperties();
    };
    panel.append(remove);
}

function renderTheme() {
    project.theme.backgroundType ||= project.theme.media ? (project.theme.media.endsWith(".mp4") ? "video" : "image") : "gradient";
    project.theme.colors ||= [project.theme.background, project.theme.accent];
    project.theme.angle ??= 135;
    $("background-type").value = project.theme.backgroundType;
    $("gradient-controls").hidden = project.theme.backgroundType !== "gradient";
    $("gradient-angle").value = project.theme.angle;
    $("theme-screensaver").checked = !!project.theme.screensaver;
    renderGradientColors();
    $("theme-name").value = project.theme.name;
    $("bg").value = project.theme.background;
    $("accent").value = project.theme.accent;
    $("motion").checked = project.theme.motion;
    renderCanvas();
    renderProperties();
}

function renderGradientColors() {
    const area = $("gradient-colors");
    area.replaceChildren();
    project.theme.colors.forEach((value, index) => {
        const row = node("div", undefined, "actions");
        const input = node("input");
        input.type = "color";
        input.value = value;
        input.style.width = "80px";
        input.oninput = () => {
            project.theme.colors[index] = input.value;
            renderCanvas();
        };
        const remove = node("button", "×");
        remove.title = "Farbe entfernen";
        remove.disabled = project.theme.colors.length <= 2;
        remove.onclick = () => {
            project.theme.colors.splice(index, 1);
            renderGradientColors();
            renderCanvas();
        };
        row.append(input, remove);
        area.append(row);
    });
}
$("background-type").onchange = () => {
    project.theme.backgroundType = $("background-type").value;
    $("gradient-controls").hidden = project.theme.backgroundType !== "gradient";
    renderCanvas();
};
$("gradient-angle").oninput = () => {
    project.theme.angle = Number($("gradient-angle").value);
    renderCanvas();
};
button("add-color", () => {
    if (project.theme.colors.length >= 6) throw new Error("Bis zu sechs Farben pro Verlauf.");
    project.theme.colors.push("#6b77c9");
    renderGradientColors();
    renderCanvas();
});
for (const [kind, label] of [
        ["clock", "Uhr"],
        ["date", "Datum"],
        ["weather", "Wetter"],
    ["timers", "Laufende Timer"],
    ["shopping", "Einkaufsliste"],
        ["music", "Wiedergabe"],
        ["text", "Eigener Text"],
        ["button", "Befehl-Kachel"]
    ]) {
    const item = node("button", "＋ " + label);
    item.onclick = () => {
        if (project.theme.widgets.length >= 24) {
            toast("Bis zu 24 Elemente pro Theme.", true);
            return;
        }
        const widget = {
            id: crypto.randomUUID(),
            kind,
            text: kind === "button" ? "Gute Nacht" : "Dein Text",
            x: 10,
            y: 15,
            width: 30,
            height: 20,
            size: kind === "clock" ? 64 : 24,
            color: "#ffffff",
            radius: 20,
            background: "#243344",
            action: kind === "button" ? "Gute Nacht" : ""
        };
        project.theme.widgets.push(widget);
        selectedWidget = widget.id;
        renderCanvas();
        renderProperties();
    };
    $("widgets").append(item);
}
$("theme-name").onchange = () => project.theme.name = $("theme-name").value.slice(0, 80);
for (const [id, key] of [
        ["bg", "background"],
        ["accent", "accent"]
    ]) $(id).oninput = () => {
    project.theme[key] = $(id).value;
    renderCanvas();
};
$("theme-screensaver").onchange = () => project.theme.screensaver = $("theme-screensaver").checked;
$("motion").onchange = () => {
    project.theme.motion = $("motion").checked;
    renderCanvas();
};
button("landscape", () => {
    portrait = false;
    renderCanvas();
});
button("portrait", () => {
    portrait = true;
    renderCanvas();
});
button("preset-calm", () => {
    project.theme = defaultTheme();
    selectedWidget = null;
    renderTheme();
});
button("preset-focus", () => {
    project.theme = defaultTheme();
    project.theme.name = "Focus";
    project.theme.widgets = project.theme.widgets.slice(0, 2);
    project.theme.background = "#101010";
    project.theme.motion = false;
    renderTheme();
});
button("clear-background", () => {
    project.theme.media = "";
    renderCanvas();
});
async function chooseFile(accept) {
    const input = $("file-input");
    input.accept = accept;
    input.value = "";
    return new Promise(resolve => {
        input.onchange = () => resolve(input.files[0] || null);
        input.oncancel = () => resolve(null);
        input.click();
    });
}
async function dataURL(file) {
    return new Promise((resolve, reject) => {
        const reader = new FileReader();
        reader.onload = () => resolve(reader.result);
        reader.onerror = () => reject(new Error("Datei nicht lesbar."));
        reader.readAsDataURL(file);
    });
}
button("background-file", async () => {
    const file = await chooseFile("image/png,image/jpeg,video/mp4");
    if (!file) return;
    if (file.size > 12 * 1024 * 1024) throw new Error("Hintergrund darf maximal 12 MB groß sein.");
    const extension = file.type === "video/mp4" ? "mp4" : file.type === "image/png" ? "png" : file.type === "image/jpeg" ? "jpg" : null;
    if (!extension) throw new Error("Bitte JPG, PNG oder MP4 auswählen.");
    const digest = [...new Uint8Array(await crypto.subtle.digest("SHA-256", await file.arrayBuffer()))].map(x => x.toString(16).padStart(2, "0")).join("");
    const name = digest + "." + extension;
    project.assets = {
        [name]: {
            extension,
            data: await dataURL(file)
        }
    };
    project.theme.media = name;
    project.theme.backgroundType = extension === "mp4" ? "video" : "image";
    renderTheme();
});
const uploadedAssets = new Set();
async function uploadBackground() {
    const name = project.theme.media;
    const asset = project.assets[name];
    const identity = $("device").value + ":" + name;
    if (!name || !asset || uploadedAssets.has(identity)) return;
    await api("asset", {extension:asset.extension, data:asset.data.split(",")[1]});
    uploadedAssets.add(identity);
}
let previewTimer;
let previewInFlight = false;
function scheduleLivePreview() {
    if (!$("live-preview").checked || !$("device").value) return;
    clearTimeout(previewTimer);
    previewTimer = setTimeout(async () => {
        if (previewInFlight) { scheduleLivePreview(); return; }
        previewInFlight = true;
        try {
            await uploadBackground();
            await api("theme", {payload:{operation:"preview", theme:project.theme}});
        } catch (error) {
            $("live-preview").checked = false;
            toast(error.message, true);
        } finally {
            previewInFlight = false;
        }
    }, 900);
}
$("themes").addEventListener("change", scheduleLivePreview);
$("canvas").addEventListener("pointerup", scheduleLivePreview);
$("themes").addEventListener("click", event => {
    if (event.target.closest(".palette button")) scheduleLivePreview();
});
async function deployTheme(operation) {
    await uploadBackground();
    await api("theme", {
        payload: {
            operation,
            theme: project.theme
        }
    });
    toast(operation === "preview" ? "Vorschau auf Home gestartet. Nach 60 Sekunden kehrt das Gerät zum gespeicherten Design zurück." : "Theme auf Home gespeichert.");
}
button("preview", () => deployTheme("preview"));
button("apply", () => deployTheme("save"));
button("restore", async () => {
    $("live-preview").checked = false;
    clearTimeout(previewTimer);
    await api("theme", {
        payload: {
            operation: "restore"
        }
    });
    toast("Gespeichertes Design wiederhergestellt.");
});
button("reset-theme", async () => {
    if (confirm("Das Studio-Theme auf Home entfernen?")) {
        await api("theme", {
            payload: {
                operation: "reset"
            }
        });
        toast("Standarddesign wiederhergestellt.");
    }
});
button("save", async () => {
    captureRoutine();
    captureSkill();
    await saveProject();
    toast("Projekt auf diesem PC gespeichert.");
});
button("export", () => {
    captureRoutine();
    captureSkill();
    const data = new Blob([JSON.stringify(project, null, 2)], {
        type: "application/json"
    });
    const link = node("a");
    link.href = URL.createObjectURL(data);
    link.download = "Aether-Studio-Projekt.json";
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 1000);
});
button("import", async () => {
    $("json-input").value = "";
    $("json-input").click();
});
$("json-input").onchange = async () => {
    try {
        const file = $("json-input").files[0];
        if (!file || file.size > 18 * 1024 * 1024) throw new Error("Projektdatei zu groß.");
        const isPackage = file.name.toLowerCase().endsWith(".zip");
        if (isPackage && file.size > 12 * 1024 * 1024) throw new Error("Community-Paket größer als 12 MB.");
        const incoming = isPackage ? await api("package-import", {data: (await dataURL(file)).split(",")[1]})
            : JSON.parse(await file.text());
        if (incoming.version !== 1 || !Array.isArray(incoming.theme?.widgets) || !Array.isArray(incoming.routines) || !Array.isArray(incoming.skills)) throw new Error("Ungültiges Studio-Projekt.");
        if (incoming.theme.widgets.length > 24 || incoming.routines.length > 30 || incoming.skills.length > 100) throw new Error("Projekt enthält zu viele Elemente.");
        for (const asset of Object.values(incoming.assets || {})) {
            if (!["jpg", "png", "mp4"].includes(asset.extension) || !/^data:(image\/(jpeg|png)|video\/mp4);base64,/.test(asset.data)) throw new Error("Ungültiger Hintergrund.");
        }
        if (isPackage) {
            incoming.routines.forEach(routine => { routine.enabled = false; });
            incoming.skills.forEach(manifest => { delete manifest.currentValues; });
        }
        project = incoming;
        project.assets ||= {};
        selectedRoutine = null;
        selectedSkill = null;
        selectedWidget = null;
        renderAll();
        toast("Projekt importiert.");
    } catch (error) {
        toast(error.message, true);
    }
};

const systemSteps = {
    close_apps: "Apps schließen",
    screensaver: "Bildschirmschoner",
    lock: "Display sperren",
    dnd_on: "Nicht stören an",
    dnd_off: "Nicht stören aus",
    alarm_check: "Wecker ansagen",
    briefing: "Briefing",
    privacy_on: "Privatsphäre an",
    privacy_off: "Privatsphäre aus",
    radio_off: "Radio aus"
};

function routine() {
    return project.routines.find(item => item.id === selectedRoutine);
}

function captureRoutine() {
    const value = routine();
    if (!value) return;
    value.name = $("routine-name").value;
    value.triggers = $("routine-triggers").value.split("\n").map(x => x.trim()).filter(Boolean);
    value.reply = $("routine-reply").value;
    value.enabled = $("routine-enabled").checked;
}

function renderRoutines() {
    const list = $("routine-list");
    list.replaceChildren();
    for (const entry of project.routines) {
        const item = node("button", undefined, "entry");
        item.append(node("strong", entry.name), node("small", entry.triggers.join(" · ")));
        item.onclick = () => {
            captureRoutine();
            selectedRoutine = entry.id;
            renderRoutines();
        };
        list.append(item);
    }
    const value = routine();
    $("routine-name").value = value?.name || "";
    $("routine-triggers").value = value?.triggers.join("\n") || "";
    $("routine-reply").value = value?.reply || "";
    $("routine-enabled").checked = value?.enabled ?? true;
    $("steps").replaceChildren();
    for (const [index, step] of(value?.steps || []).entries()) {
        const row = node("div", undefined, "step");
        const type = node("select");
        type.append(option("command", "Sprachbefehl"), option("system", "Systemaktion"));
        type.value = step.type;
        type.onchange = () => {
            captureRoutine();
            step.type = type.value;
            step.value = type.value === "system" ? "radio_off" : "";
            renderRoutines();
        };
        const input = node(step.type === "system" ? "select" : "input");
        if (step.type === "system")
            for (const [id, label] of Object.entries(systemSteps)) input.append(option(id, label));
        input.value = step.value;
        input.onchange = () => step.value = input.value;
        const up = node("button", "↑");
        up.title = "Nach oben";
        up.onclick = () => {
            captureRoutine();
            if (index > 0)[value.steps[index - 1], value.steps[index]] = [value.steps[index], value.steps[index - 1]];
            renderRoutines();
        };
        const remove = node("button", "×");
        remove.title = "Schritt entfernen";
        remove.onclick = () => {
            captureRoutine();
            value.steps.splice(index, 1);
            renderRoutines();
        };
        row.append(type, input, up, remove);
        $("steps").append(row);
    }
}
button("new-routine", () => {
    captureRoutine();
    const value = {
        id: "routine_" + Date.now(),
        name: "Neue Routine",
        triggers: ["Mein Ablauf"],
        steps: [{
            type: "command",
            value: "Musik leiser"
        }],
        reply: "",
        enabled: true
    };
    project.routines.push(value);
    selectedRoutine = value.id;
    renderRoutines();
});
button("add-step", () => {
    captureRoutine();
    if (!routine()) throw new Error("Lege zuerst eine Routine an.");
    routine().steps.push({
        type: "command",
        value: ""
    });
    renderRoutines();
});
button("deploy-routine", async () => {
    captureRoutine();
    if (!routine()?.triggers.length || !routine().steps.length) throw new Error("Auslöser und Schritte fehlen.");
    await api("routine", {
        payload: {
            operation: "save",
            routine: routine()
        }
    });
    await saveProject();
    toast("Routine auf Home gespeichert.");
});
button("delete-routine", async () => {
    const value = routine();
    if (!value || !confirm("Routine entfernen?")) return;
    await api("routine", {
        payload: {
            operation: "delete",
            id: value.id
        }
    });
    project.routines = project.routines.filter(x => x !== value);
    selectedRoutine = null;
    renderRoutines();
});
button("test-routine", async () => {
    captureRoutine();
    if (!routine()?.triggers[0]) throw new Error("Sprachbefehl fehlt.");
    if (confirm("Die auf Home gespeicherte Routine jetzt ausführen?")) {
        await api("remote", {
            request: {
                action: "command",
                args: {
                    text: routine().triggers[0]
                }
            }
        });
        toast("Befehl an Home gesendet.");
    }
});

function skill() {
    return project.skills.find(item => item.id === selectedSkill);
}

function newAction() {
    return {
        id: "action_" + Date.now(),
        title: "Neue Aktion",
        phrases: ["Mein Befehl"],
        params: [],
        risk: "medium",
        handler: {
            type: "builtin",
            builtin: "media.volume",
            args: {
                direction: "down"
            }
        },
        response: "Erledigt."
    };
}

function captureSkill() {
    const value = skill();
    if (!value) return;
    const id = $("skill-id").value;
    value.name = $("skill-name").value;
    value.id = id;
    selectedSkill = id;
    value.description = $("skill-description").value;
    value.versionCode = Number($("skill-version").value) || 1;
    value.version = "1.0." + value.versionCode;
    value.network = {
        allowedHosts: [],
        allowLocalNetwork: true
    };
    for (const action of value.actions)
        if (action.handler.type === "http") {
            try {
                const host = new URL(action.handler.http.url).hostname;
                if (!value.network.allowedHosts.includes(host)) value.network.allowedHosts.push(host);
            } catch {}
        }
    $("manifest").value = JSON.stringify(value, null, 2);
}

function renderSkills() {
    const list = $("skill-list");
    list.replaceChildren();
    for (const entry of project.skills) {
        const item = node("button", undefined, "entry");
        item.append(node("strong", entry.name), node("small", entry.id));
        item.onclick = () => {
            captureSkill();
            selectedSkill = entry.id;
            renderSkills();
        };
        list.append(item);
    }
    const value = skill();
    $("skill-name").value = value?.name || "";
    $("skill-id").value = value?.id || "";
    $("skill-description").value = value?.description || "";
    $("skill-version").value = value?.versionCode || 1;
    $("manifest").value = value ? JSON.stringify(value, null, 2) : "";
    $("skill-actions").replaceChildren();
    for (const [index, action] of(value?.actions || []).entries()) {
        const box = node("div", undefined, "skill-action");
        field(box, "Aktionsname", action.title, "text", v => {
            action.title = v;
            captureSkill();
        });
        const phrases = node("textarea");
        phrases.rows = 2;
        phrases.value = action.phrases.join("\n");
        phrases.placeholder = "Sprachbefehle · ein Satz pro Zeile";
        phrases.onchange = () => {
            action.phrases = phrases.value.split("\n").map(x => x.trim()).filter(Boolean);
            captureSkill();
        };
        box.append(phrases);
        const type = node("select");
        type.append(option("builtin", "Vorhandene Home-Aktion"), option("http", "HTTP-Schnittstelle"));
        type.value = action.handler.type;
        type.onchange = () => {
            action.handler = type.value === "builtin" ? {
                type: "builtin",
                builtin: "media.volume",
                args: {
                    direction: "down"
                }
            } : {
                type: "http",
                http: {
                    method: "GET",
                    url: "https://mein-geraet.example/",
                    contentType: "application/json"
                }
            };
            renderSkills();
        };
        box.append(type);
        if (action.handler.type === "builtin") {
            const select = node("select");
            const builtins = snapshot?.studio?.builtins || ["media.volume", "media.key", "weather.current"];
            for (const id of builtins) select.append(option(id, id));
            select.value = action.handler.builtin;
            select.onchange = () => {
                action.handler.builtin = select.value;
                captureSkill();
            };
            box.append(select);
            field(box, "Argumente als JSON", JSON.stringify(action.handler.args || {}), "text", v => {
                try {
                    action.handler.args = JSON.parse(v);
                    captureSkill();
                } catch {
                    toast("Argumente sind kein gültiges JSON.", true);
                }
            });
        } else {
            field(box, "HTTP-Methode", action.handler.http.method, "text", v => {
                action.handler.http.method = v.toUpperCase();
                captureSkill();
            });
            field(box, "URL", action.handler.http.url, "url", v => {
                action.handler.http.url = v;
                captureSkill();
            });
            field(box, "JSON-Body", action.handler.http.body || "", "text", v => {
                action.handler.http.body = v;
                captureSkill();
            });
        }
        field(box, "Antwort nach Erfolg", action.response || "", "text", v => {
            action.response = v;
            captureSkill();
        });
        const remove = node("button", "Aktion entfernen", "danger");
        remove.onclick = () => {
            value.actions.splice(index, 1);
            renderSkills();
        };
        box.append(remove);
        $("skill-actions").append(box);
    }
}

function validateSkill(value) {
    if (!value || !/^custom\.[a-z0-9_]+$/.test(value.id) || !value.name?.trim()) throw new Error("Name und ID im Format custom.mein_skill erforderlich.");
    if (!value.actions?.length || value.actions.length > 20) throw new Error("Ein Skill braucht 1 bis 20 Aktionen.");
    for (const action of value.actions) {
        if (!action.phrases?.length || !action.title?.trim()) throw new Error("Jede Aktion braucht einen Namen und mindestens einen Sprachbefehl.");
        if (action.handler.type === "http") {
            const url = new URL(action.handler.http.url);
            if (!["https:", "http:"].includes(url.protocol) || url.username || url.password) throw new Error("Ungültige HTTP-URL. Zugangsdaten gehören in Home-Einstellungen.");
        } else if (action.handler.type !== "builtin") throw new Error("Unbekannter Aktionstyp.");
    }
    return true;
}
button("new-skill", () => {
    captureSkill();
    const value = {
        schemaVersion: 1,
        id: "custom.skill_" + Date.now(),
        name: "Mein Skill",
        version: "1.0.1",
        versionCode: 1,
        category: "smart_home",
        description: "",
        author: "Aether Studio",
        icon: "extension",
        network: {
            allowedHosts: [],
            allowLocalNetwork: true
        },
        settings: [],
        actions: [newAction()]
    };
    project.skills.push(value);
    selectedSkill = value.id;
    renderSkills();
});
button("add-action", () => {
    captureSkill();
    if (!skill()) throw new Error("Lege zuerst einen Skill an.");
    skill().actions.push(newAction());
    renderSkills();
});
button("manifest-load", () => {
    const value = JSON.parse($("manifest").value);
    validateSkill(value);
    const index = project.skills.findIndex(x => x.id === selectedSkill);
    if (index >= 0) project.skills[index] = value;
    else project.skills.push(value);
    selectedSkill = value.id;
    renderSkills();
    toast("Manifest übernommen.");
});
button("validate-skill", async () => {
    captureSkill();
    validateSkill(skill());
    const report = await api("validate-skill", {
        manifest: skill()
    });
    if (!report.valid) throw new Error(report.errors.join(" "));
    toast("Vorprüfung bestanden. " + report.warnings.join(" · "));
});
button("submit-skill", async () => {
    captureSkill();
    validateSkill(skill());
    const result = await api("submit-skill", {
        manifest: skill()
    });
    if (!result.ok) throw new Error(result.errors.join(" "));
    toast("GitHub-Entwurf geöffnet. Prüfe den Inhalt und sende ihn ab. Erst nach Freigabe erscheint der Skill im Store.");
});
button("deploy-skill", async () => {
    captureSkill();
    validateSkill(skill());
    await api("skill", {
        payload: {
            manifest: skill()
        }
    });
    await saveProject();
    toast("Skill auf Home installiert.");
});

const advancedFields = [
    ["userName", "Dein Name", "text"],
    ["language", "Erkennungssprache", "select", ["de-DE", "de-AT", "de-CH", "en-US"]],
    ["speechRate", "Sprechtempo", "number", 0.5, 2],
    ["speechPitch", "Stimmlage", "number", 0.5, 2],
    ["saverDelay", "Bildschirmschoner nach Minuten · 0 = automatisch", "number", 0, 120],
    ["brightness", "Displayhelligkeit · Prozent", "number", 1, 100],
    ["wakeEnabled", "Aktivierungswort eingeschaltet", "checkbox"],
    ["backgroundListening", "Im Hintergrund zuhören", "checkbox"],
    ["conversation", "Gespräch nach Antwort fortsetzen", "checkbox"],
    ["context", "Anschlussfragen verstehen", "checkbox"],
    ["bargeIn", "Mit Aktivierungswort unterbrechen", "checkbox"],
    ["autostart", "Nach Gerätestart öffnen", "checkbox"],
    ["briefing", "Morgen-Briefing", "checkbox"],
    ["updateMode", "App-Updates", "select", ["OFF", "NOTIFY", "DOWNLOAD_WIFI", "DOWNLOAD_ANY"]]
];

function renderConfiguration() {
    const area = $("advanced-settings");
    area.replaceChildren();
    for (const [key, label, type, values, max] of advancedFields) {
        const wrapper = node("label", label);
        const input = node(type === "select" ? "select" : "input");
        input.dataset.config = key;
        if (type === "select")
            for (const value of values) input.append(option(value, value));
        else input.type = type;
        if (type === "number") {
            input.min = values;
            input.max = max;
            input.step = key.startsWith("speech") ? "0.1" : "1";
        }
        if (type === "checkbox") {
            input.checked = !!snapshot.studio.configuration[key];
            wrapper.className = "check";
        } else input.value = snapshot.studio.configuration[key] ?? (key === "brightness" ? 50 : "");
        wrapper.append(input);
        area.append(wrapper);
    }
    const select = $("configure-skill");
    select.replaceChildren(option("", "Skill auswählen"));
    for (const manifest of snapshot.studio.skills)
        if (manifest.settings?.length) select.append(option(manifest.id, manifest.name));
}
$("configure-skill").onchange = () => {
    $("skill-configuration").replaceChildren();
    const manifest = snapshot?.studio.skills.find(item => item.id === $("configure-skill").value);
    for (const setting of manifest?.settings || []) {
        const wrapper = node("label", setting.label);
        const input = node(setting.type === "choice" ? "select" : "input");
        if (setting.type === "choice")
            for (const value of setting.options) input.append(option(value.value, value.label));
        else input.type = setting.type === "secret" ? "password" : setting.type === "boolean" ? "checkbox" : setting.type === "number" ? "number" : "text";
        input.dataset.setting = setting.key;
        if (setting.type === "secret") {
            input.placeholder = "Nur ausfüllen, wenn du den Wert ändern möchtest";
            input.autocomplete = "off";
        } else if (setting.type === "boolean") input.checked = (manifest.currentValues?.[setting.key] ?? setting.default) === "true";
        else input.value = manifest.currentValues?.[setting.key] ?? setting.default ?? "";
        wrapper.append(input);
        $("skill-configuration").append(wrapper);
    }
};
button("advanced-save", async () => {
    const payload = {};
    document.querySelectorAll("[data-config]").forEach(input => payload[input.dataset.config] = input.type === "checkbox" ? input.checked : input.value);
    await api("configuration", {
        payload
    });
    toast("Geräteeinstellungen übertragen.");
});
button("skill-settings-save", async () => {
    const values = {};
    document.querySelectorAll("[data-setting]").forEach(input => {
        if (input.type === "password" && !input.value) return;
        values[input.dataset.setting] = input.type === "checkbox" ? String(input.checked) : input.value;
    });
    await api("skill-settings", {
        payload: {
            id: $("configure-skill").value,
            values
        }
    });
    document.querySelectorAll('[data-setting][type="password"]').forEach(input => input.value = "");
    toast("Skill-Einstellungen übertragen.");
});
async function renderDevices() {
    devices = await api("devices");
    const previous = $("device").value;
    $("device").replaceChildren(option("", "Gerät auswählen"));
    for (const device of devices) $("device").append(option(device.id, device.name));
    $("device").value = devices.some(x => x.id === previous) ? previous : devices[0]?.id || "";
}
async function refresh() {
    if (!$("device").value) return;
    snapshot = await api("snapshot");
    $("connection").textContent = "● " + devices.find(x => x.id === $("device").value)?.name;
    $("wake").value = snapshot.settings.wakeWord;
    $("mic").value = snapshot.settings.mic;
    $("sensitivity").value = snapshot.settings.sensitivity;
    $("speak").checked = snapshot.settings.speakReplies;
    $("device-status").textContent = "Verbunden · Geräteverwaltung freigegeben";
    for (const routine of snapshot.studio.routines)
        if (!project.routines.some(x => x.id === routine.id)) project.routines.push(routine);
    for (const manifest of snapshot.studio.skills)
        if (manifest.id.startsWith("custom.") && !project.skills.some(x => x.id === manifest.id)) project.skills.push(manifest);
    renderRoutines();
    renderSkills();
    renderCanvas();
    renderConfiguration();
}
button("refresh", refresh);
$("device").onchange = () => refresh().catch(error => toast(error.message, true));
button("connect", () => $("pair-dialog").showModal());
button("pair-cancel", () => $("pair-dialog").close());
button("discover", async () => {
    $("found").replaceChildren(node("p", "Suche läuft …", "hint"));
    const found = await api("discover");
    $("found").replaceChildren();
    for (const device of found) {
        const item = node("button", device.name + " · " + device.host);
        item.type = "button";
        item.onclick = () => {
            $("host").value = device.host;
            $("port").value = device.port;
        };
        $("found").append(item);
    }
    if (!found.length) $("found").append(node("p", "Kein Gerät gefunden. IP und Port aus Home eingeben.", "hint"));
});
$("pair-form").onsubmit = async event => {
    event.preventDefault();
    try {
        await api("pair", {
            host: $("host").value,
            port: Number($("port").value),
            code: $("pair-code").value
        });
        $("pair-code").value = "";
        $("pair-dialog").close();
        await renderDevices();
        await refresh();
        toast("Mit Home verbunden.");
    } catch (error) {
        toast(error.message, true);
    }
};
button("settings-save", async () => {
    await api("settings", {
        settings: {
            wakeWord: $("wake").value,
            sensitivity: Number($("sensitivity").value),
            mic: $("mic").value,
            speakReplies: $("speak").checked
        }
    });
    toast("Einstellungen auf Home gespeichert.");
});
button("forget-device", async () => {
    if (confirm("Kopplung von diesem PC entfernen?")) {
        await api("forget");
        snapshot = null;
        await renderDevices();
        $("connection").textContent = "Lokal auf diesem PC";
    }
});
button("send-command", async () => {
    if (!$("command").value.trim()) return;
    await api("remote", {
        request: {
            action: "command",
            args: {
                text: $("command").value
            }
        }
    });
    toast("Befehl gesendet.");
});
document.querySelectorAll("[data-media]").forEach(item => item.onclick = () => api("remote", {
    request: {
        action: "media",
        args: {
            key: item.dataset.media
        }
    }
}).catch(e => toast(e.message, true)));
$("volume").oninput = () => $("volume-value").textContent = $("volume").value + " %";
$("volume").onchange = () => api("remote", {
    request: {
        action: "volume",
        args: {
            percent: $("volume").value
        }
    }
}).catch(e => toast(e.message, true));
button("send-file", async () => {
    const file = await chooseFile("*/*");
    if (!file) return;
    if (file.size > 12 * 1024 * 1024) throw new Error("Maximal 12 MB.");
    const data = await dataURL(file);
    await api("file", {
        name: file.name,
        mime: file.type || "application/octet-stream",
        data: data.split(",")[1]
    });
    toast("Datei an Home gesendet.");
});
button("list-files", async () => {
    const files = await api("files", {
        payload: {}
    });
    const area = $("device-files");
    area.replaceChildren();
    if (!files.length) area.append(node("p", "Keine Dateien im Home-Posteingang.", "hint"));
    for (const file of files) {
        const row = node("div", undefined, "step");
        row.append(node("span", file.name));
        const download = node("button", file.mime.startsWith("image/") ? "Ansehen / speichern" : "Herunterladen");
        download.onclick = async () => {
            try {
                const content = await api("download-file", {
                    payload: {
                        id: file.id
                    }
                });
                const binary = Uint8Array.from(atob(content.data), c => c.charCodeAt(0));
                const blob = new Blob([binary], {
                    type: content.mime
                });
                const url = URL.createObjectURL(blob);
                if (file.mime.startsWith("image/")) {
                    const image = node("img");
                    image.src = url;
                    image.style.maxWidth = "100%";
                    image.alt = file.name;
                    area.append(image);
                }
                const link = node("a");
                link.href = url;
                link.download = content.name;
                link.click();
                setTimeout(() => URL.revokeObjectURL(url), 60000);
            } catch (error) {
                toast(error.message, true);
            }
        };
        row.append(download);
        area.append(row);
    }
});

function renderAll() {
    renderTheme();
    renderRoutines();
    renderSkills();
}
new ResizeObserver(() => renderCanvas()).observe($("canvas-wrap"));
(async () => {
    try {
        const saved = await api("project-load");
        if (saved) project = saved;
        renderAll();
        await renderDevices();
        if ($("device").value) await refresh();
    } catch (error) {
        renderAll();
        toast(error.message, true);
    }
})();
