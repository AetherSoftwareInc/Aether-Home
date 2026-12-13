"use strict";

let spaceState = {room: {}, schedules: [], jobs: []};
let spaceDraft = null;
let spaceJobId = null;
const knownRooms = new Map();

async function loadRooms() {
    await Promise.all(devices.map(async device => {
        try {
            const state = await api("workspace", {device: device.id, payload: {}});
            knownRooms.set(device.id, state.room);
        } catch { knownRooms.delete(device.id); }
    }));
    const area = $("space-rooms");
    area.replaceChildren();
    for (const device of devices) {
        const assignment = knownRooms.get(device.id);
        const label = assignment?.room ? assignment.room + " · " + assignment.role : device.name;
        const entry = node("button", label);
        entry.onclick = () => {
            $("device").value = device.id;
            $("device").dispatchEvent(new Event("change"));
        };
        area.append(entry);
    }
}

async function loadSpace() {
    const target = $("device").value;
    const updated = await api("workspace", {device: target, payload: {}});
    if (target !== $("device").value) return;
    spaceState = updated;
    $("space-room").value = updated.room.room;
    $("space-role").value = updated.room.role;
    $("space-device").textContent = devices.find(device => device.id === target)?.name || "Aether Home";
    renderSpaceJobs();
    renderScheduledBoards();
}

document.querySelector('[data-page="workspace"]').addEventListener("click", () => {
    if ($("device").value) { loadSpace().catch(error => toast(error.message, true)); loadRooms(); }
});
$("device").addEventListener("change", () => {
    spaceJobId = null;
    spaceDraft = null;
    $("space-adopt").disabled = true;
    $("space-simulation").textContent = "";
    if (!$("workspace").hidden && $("device").value) loadSpace().catch(error => toast(error.message, true));
});

button("space-load", loadSpace);
button("space-assign", async () => {
    await api("room", {payload: {room: $("space-room").value.trim(), role: $("space-role").value.trim()}});
    await loadSpace();
    await loadRooms();
    toast("Raum und Rolle gespeichert.");
});
button("board-plan", async () => {
    if (!$("board-time").value) throw new Error("Wähle eine Uhrzeit.");
    const [hour, minute] = $("board-time").value.split(":").map(Number);
    await uploadBackground();
    const choice = $("board-days").value;
    const days = {all: [1, 2, 3, 4, 5, 6, 7], weekdays: [1, 2, 3, 4, 5], weekend: [6, 7]}[choice];
    const id = "board_" + hour + "_" + minute + "_" + choice;
    await api("board", {payload: {id, hour, minute, days, theme: clone(project.theme)}});
    await loadSpace();
    toast("Board zur gewählten Uhrzeit eingeplant.");
});

function renderScheduledBoards() {
    const area = $("space-boards");
    area.replaceChildren();
    for (const board of spaceState.schedules) {
        const row = node("div", undefined, "step");
        const time = [board.hour, board.minute].map(value => String(value).padStart(2, "0")).join(":");
        row.append(node("span", time + " · " + board.theme.name));
        const remove = node("button", "Entfernen");
        remove.onclick = async () => {
            try {
                await api("board", {payload: {remove: board.id}});
                await loadSpace();
            } catch (error) { toast(error.message, true); }
        };
        row.append(remove);
        area.append(row);
    }
}

button("space-draft", async () => {
    $("space-adopt").disabled = true;
    const draft = await api("draft", {payload: {prompt: $("space-prompt").value.trim()}});
    if (!Array.isArray(draft.widgets) || !Array.isArray(draft.commands) || typeof draft.name !== "string" ||
        typeof draft.trigger !== "string" || !draft.commands.length || !draft.trigger.trim()) throw new Error("Der KI-Entwurf war unvollständig.");
    const kinds = new Set(["clock", "date", "weather", "music", "text"]);
    const theme = defaultTheme();
    theme.name = draft.name.slice(0, 80).trim() || "Entwurf";
    theme.widgets = draft.widgets.filter(widget => widget && kinds.has(widget.kind)).slice(0, 4)
        .map((widget, index) => ({...theme.widgets[index], kind: widget.kind, text: String(widget.text || "").slice(0, 240)}));
    const commands = draft.commands.filter(command => typeof command === "string" && command.trim()).slice(0, 6);
    if (!commands.length || !theme.widgets.length) throw new Error("Der Entwurf braucht Widgets und Befehle.");
    const routine = {
        id: "routine_" + crypto.randomUUID(), name: theme.name, triggers: [draft.trigger.slice(0, 120)],
        steps: commands.map(value => ({type: "command", value: value.slice(0, 240)})), reply: "", enabled: false
    };
    const plan = draft.schedule;
    const schedule = plan && Number.isInteger(plan.hour) && plan.hour >= 0 && plan.hour < 24 &&
        Number.isInteger(plan.minute) && plan.minute >= 0 && plan.minute < 60 && Array.isArray(plan.days)
        ? {...plan, days: plan.days.filter(day => Number.isInteger(day) && day >= 1 && day <= 7)} : null;
    spaceDraft = {theme, routine, schedule};
    $("space-simulation").textContent = [
        "Vorschau · keine Befehle wurden ausgeführt",
        "Gerät: " + $("space-device").textContent,
        "Board: " + theme.widgets.map(widgetText).join(" · "),
        "Auslöser: " + routine.triggers[0],
        ...(schedule ? ["Geplante Uhrzeit: " + [schedule.hour, schedule.minute].map(value => String(value).padStart(2, "0")).join(":")] : []),
        ...routine.steps.map((step, index) => (index + 1) + ". " + step.value)
    ].join("\n");
    $("space-adopt").disabled = false;
});
button("space-adopt", () => {
    if (!spaceDraft) return;
    captureRoutine();
    project.theme = spaceDraft.theme;
    project.routines.push(spaceDraft.routine);
    selectedRoutine = spaceDraft.routine.id;
    selectedWidget = null;
    renderAll();
    if (spaceDraft.schedule) {
        const {hour, minute, days} = spaceDraft.schedule;
        $("board-time").value = [hour, minute].map(value => String(value).padStart(2, "0")).join(":");
        if (days.join(",") === "1,2,3,4,5") $("board-days").value = "weekdays";
        else if (days.join(",") === "6,7") $("board-days").value = "weekend";
    }
    page("themes");
    toast("Board und deaktivierte Routine sind jetzt in den Editoren.");
});

async function createSlides(files, device) {
    const slides = [];
    for (const file of files) {
        if (!["image/jpeg", "image/png"].includes(file.type) || file.size > 12 * 1024 * 1024)
            throw new Error("JPG oder PNG bis 12 MB pro Bild.");
        const data = await dataURL(file);
        const remote = await api("asset", {device, extension: file.type === "image/png" ? "png" : "jpg", data: data.split(",")[1]});
        slides.push({file: remote.name, title: file.name.replace(/\.[^.]+$/, "").slice(0, 120)});
    }
    return slides;
}
button("job-create", () => {
    if (!$("device").value) throw new Error("Wähle das Home-Display aus.");
    if (!$("job-title").value.trim()) throw new Error("Gib der Slideshow einen Titel.");
    $("job-photos").value = "";
    $("job-photos").click();
});
$("job-photos").addEventListener("change", async () => {
    const target = $("device").value;
    const title = $("job-title").value.trim();
    const photos = Array.from($("job-photos").files);
    if (!photos.length) return;
    try {
        if (photos.length > 24) throw new Error("Bis zu 24 Bilder pro Slideshow.");
        const slides = await createSlides(photos, target);
        const job = await api("job", {device: target, payload: {operation: "save", job: {
            id: "job_" + crypto.randomUUID(), revision: 0, status: "draft", title, slides
        }}});
        if (target === $("device").value) {
            spaceJobId = job.id;
            await loadSpace();
        }
        toast("Entwurf gespeichert. Du kannst ihn jetzt am Handy öffnen.");
    } catch (error) { toast(error.message, true); }
});

function renderSpaceJobs() {
    const list = $("space-jobs");
    const editor = $("job-edit");
    list.replaceChildren();
    editor.replaceChildren();
    const states = {draft: "Entwurf", paused: "Pausiert", presented: "Angezeigt"};
    for (const job of spaceState.jobs) {
        const entry = node("button", job.title + " · " + states[job.status], "entry");
        entry.onclick = () => { spaceJobId = job.id; renderSpaceJobs(); };
        list.append(entry);
    }
    const job = spaceState.jobs.find(item => item.id === spaceJobId);
    if (!job) return;
    field(editor, "Auftragstitel", job.title, "text", value => job.title = value.slice(0, 100));
    job.slides.forEach((slide, index) => {
        const row = node("div", undefined, "step");
        field(row, "Bild " + (index + 1), slide.title, "text", title => slide.title = title.slice(0, 120));
        const up = node("button", "↑");
        up.setAttribute("aria-label", "Bild nach oben verschieben");
        up.disabled = index === 0;
        up.onclick = () => {
            job.slides.splice(index - 1, 0, job.slides.splice(index, 1)[0]);
            renderSpaceJobs();
        };
        row.append(up);
        editor.append(row);
    });
    const actions = node("div", undefined, "actions");
    const controls = [["Speichern", "save"], [job.status === "paused" ? "Fortsetzen" : "Pausieren", job.status === "paused" ? "resume" : "pause"],
        ["Auf Display anzeigen", "present"], ["Löschen", "delete"]];
    for (const [label, operation] of controls) {
        const control = node("button", label);
        control.disabled = operation === "present" && job.status === "paused";
        control.onclick = async () => {
            if (operation === "present" && !confirm("Slideshow auf " + $("space-device").textContent + " anzeigen?")) return;
            if (operation === "delete" && !confirm("Auftrag löschen?")) return;
            control.disabled = true;
            try {
                await api("job", {payload: {job, operation}});
                await loadSpace();
                toast(operation === "present" ? "Slideshow angezeigt." : "Auftrag aktualisiert.");
            } catch (error) { toast(error.message, true); }
            finally { control.disabled = false; }
        };
        actions.append(control);
    }
    editor.append(actions);
}

function packageProject() {
    const pack = clone(project);
    pack.routines = pack.routines.filter(routine => !routine.builtin);
    pack.skills.forEach(manifest => delete manifest.currentValues);
    return pack;
}

async function prepareCommunityPackage(review) {
    captureRoutine();
    captureSkill();
    const pack = {...packageProject(), packageName: $("space-package").value.trim()};
    if (!pack.packageName) throw new Error("Gib dem Paket einen Namen.");
    if (review) {
        for (const manifest of pack.skills) {
            const report = await api("validate-skill", {manifest});
            if (!report.valid) throw new Error(report.errors.join(" "));
        }
    }
    const bundle = await api("package-zip", {project: pack});
    const bytes = Uint8Array.from(atob(bundle.data), character => character.charCodeAt(0));
    const url = URL.createObjectURL(new Blob([bytes], {type: "application/zip"}));
    const link = node("a");
    link.href = url;
    link.download = "Aether-Community-Paket.zip";
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    if (review) toast("Vorprüfung abgeschlossen. Das Paket ist für die manuelle Community-Freigabe exportiert.");
}
button("space-import", () => { $("json-input").value = ""; $("json-input").click(); });
button("space-export", () => prepareCommunityPackage(false));
button("space-review", () => prepareCommunityPackage(true));
button("space-review-open", async () => {
    captureSkill();
    const title = $("space-package").value.trim();
    if (!title) throw new Error("Gib dem Paket einen Namen.");
    await api("review-package", {title, skills: packageProject().skills});
    toast("Einreichungsentwurf geöffnet. Hänge das exportierte Paket als ZIP an.");
});
button("space-install-pack", async () => {
    const device = $("device").value;
    if (!device) throw new Error("Wähle ein Home-Gerät.");
    captureRoutine();
    captureSkill();
    const pack = packageProject();
    for (const manifest of pack.skills) {
        const report = await api("validate-skill", {manifest});
        if (!report.valid) throw new Error(report.errors.join(" "));
    }
    const hosts = [...new Set(pack.skills.flatMap(manifest => manifest.network?.allowedHosts || []))];
    const summary = "Auf " + $("space-device").textContent + " übernehmen?\nBoard: " + pack.theme.name
        + "\nRoutinen: " + pack.routines.map(routine => routine.name).join(", ")
        + "\nSkills: " + pack.skills.map(skill => skill.name).join(", ")
        + "\nNetzwerkzugriffe: " + (hosts.join(", ") || "keine angegeben");
    if (!confirm(summary)) return;
    let installed = 0;
    try {
        const asset = pack.assets[pack.theme.media];
        if (asset) await api("asset", {device, extension: asset.extension, data: asset.data.split(",")[1]});
        for (const routine of pack.routines) {
            await api("routine", {device, payload: {operation: "save", routine: {...routine, enabled: false}}});
            installed++;
        }
        for (const manifest of pack.skills) {
            await api("skill", {device, payload: {manifest}});
            installed++;
        }
        await api("theme", {device, payload: {operation: "save", theme: pack.theme}});
    } catch (error) {
        throw new Error(installed + " Routinen oder Skills übertragen. Das Board wurde nicht übernommen. " + error.message);
    }
    toast("Board und Paketbestandteile übertragen. Routinen können auf Home aktiviert werden.");
});
button("serial-find", async () => {
    const ports = await api("serial-ports");
    $("serial-port").replaceChildren(option("", "Anschluss auswählen"));
    for (const port of ports) $("serial-port").append(option(port.port, port.port + " · " + port.name));
    if (!ports.length) toast("Kein USB-Seriell-Anschluss gefunden.");
});
button("serial-connect", async () => {
    await api("serial-start", {port: $("serial-port").value, button: $("serial-command").value});
    $("serial-state").textContent = "Verbunden";
});
button("serial-stop", async () => {
    await api("serial-stop");
    $("serial-state").textContent = "Verbindung wird getrennt.";
});
setInterval(() => {
    if (!$("workspace").hidden) api("serial-status").then(status =>
        $("serial-state").textContent = status.message || "").catch(() => {});
}, 2500);

button("space-announce", async () => {
    const text = $("space-announcement").value.trim();
    if (!text) throw new Error("Gib zuerst eine Durchsage ein.");
    if (!confirm("Durchsage an " + $("space-device").textContent + " senden?")) return;
    await api("room-announce", {payload: {from: "Aether Studio", text}});
    toast("Durchsage an das ausgewählte Gerät gesendet.");
});
button("space-start-timer", async () => {
    const device = $("device").value;
    if (!device) throw new Error("Wähle ein Home-Gerät.");
    const minutes = Number($("space-timer").value);
    if (!Number.isInteger(minutes) || minutes < 1 || minutes > 180) throw new Error("Wähle 1 bis 180 Minuten.");
    await api("remote", {device, request: {action: "command", args: {text: "Stell einen Timer auf " + minutes + " Minuten"}}});
    toast("Timerbefehl an " + $("space-device").textContent + " gesendet.");
});
button("board-kitchen", () => {
    const theme = defaultTheme();
    theme.name = "Küchenboard";
    theme.widgets = [
        {...theme.widgets[0], kind: "timers", size: 31, height: 55},
        {...theme.widgets[2], kind: "text", size: 22, height: 29, text: "Rezeptschritte hier eintragen"},
        {...theme.widgets[3], kind: "shopping", height: 30, y: 45}
    ];
    captureRoutine();
    const routine = {
        id: "routine_" + crypto.randomUUID(), name: "Kochmodus", triggers: ["Starte Kochmodus"],
        steps: [{type: "command", value: "Musik leiser"}], enabled: false, reply: ""
    };
    project.theme = theme;
    project.routines.push(routine);
    selectedWidget = null;
    selectedRoutine = routine.id;
    renderAll();
    page("themes");
    toast("Küchenboard und Kochroutine sind bereit zum Bearbeiten.");
});
