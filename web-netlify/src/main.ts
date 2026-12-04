import { PDFDocument } from "pdf-lib"

interface PrintJob {
  job_id: string
  filename: string
  paper_size: string
  media_type: string
  color_mode: string
  copies: number
  page_set: string
  page_ranges: string
  output_order: string
  status: string
  detail: string
  bytes_sent: number
}

interface RelayStatusPayload {
  print_mode: string
  printer: {
    online: boolean
    printer_connected: boolean
    paper_empty: boolean
    port_error?: boolean
    usb_vid_pid?: string
    device_id_str?: string
    usb_debug?: string
    printer_state?: { state?: string; detail?: string; support_code?: string }
  }
  jobs: PrintJob[]
}

const DIRECT_UPLOAD_THRESHOLD_BYTES = 4 * 1024 * 1024

let activeUploadBlob: File | Blob | null = null
let activeUploadName = ""
let activeDuplexMode: "single" | "duplex" | "custom" = "single"
let pollHandle: number | null = null

const $ = <T extends HTMLElement>(id: string): T => document.getElementById(id) as T

function showNotice(message: string): void {
  const el = $("authNotice")
  if (!message) {
    el.classList.add("hidden")
    el.textContent = ""
    return
  }
  el.textContent = message
  el.classList.remove("hidden")
}

function setUnlocked(unlocked: boolean): void {
  $("authSection").classList.toggle("hidden", unlocked)
  $("appSection").classList.toggle("hidden", !unlocked)
  $("topActions").classList.toggle("hidden", !unlocked)
  if (unlocked) {
    startPolling()
  } else {
    stopPolling()
    $("topDot").className = "dot"
  }
}

function startPolling(): void {
  stopPolling()
  pollHandle = window.setInterval(() => {
    void refreshStatus()
  }, 2500)
}

function stopPolling(): void {
  if (pollHandle !== null) {
    window.clearInterval(pollHandle)
    pollHandle = null
  }
}

async function apiFetch(input: string, init?: RequestInit): Promise<Response> {
  return fetch(input, { credentials: "same-origin", ...init })
}

function renderStatus(data: RelayStatusPayload): void {
  const p = data.printer
  const bridgeDot = $("bridgeDot")
  const bridgeText = $("bridgeText")
  const printerDot = $("printerDot")
  const printerText = $("printerText")
  const topDot = $("topDot")
  const detail = $("usbDetailText")

  $("relayModeLabel").textContent = `Mode: ${data.print_mode}`

  if (p.online) {
    bridgeDot.className = "dot ok"
    bridgeText.textContent = "Shrike-Fi Online"
  } else {
    bridgeDot.className = "dot"
    bridgeText.textContent = "Shrike-Fi Offline"
  }

  const pState = p.printer_state?.state ?? ""
  const pDetail = p.printer_state?.detail ?? ""
  const code = p.printer_state?.support_code ? ` (#${p.printer_state.support_code})` : ""

  if (!p.online || !p.printer_connected) {
    printerDot.className = "dot"
    topDot.className = "dot"
    printerText.textContent = p.online ? "USB Printer Unplugged" : "Printer Disconnected"
  } else if (p.paper_empty || pDetail.includes("media_empty")) {
    printerDot.className = "dot warn"
    topDot.className = "dot warn"
    printerText.textContent = "Paper Empty"
  } else if (pState === "stopped" || p.port_error) {
    printerDot.className = "dot warn"
    topDot.className = "dot warn"
    printerText.textContent = `Attention: ${pDetail || pState}${code}`
  } else if (pState === "processing" || pState === "printing") {
    printerDot.className = "dot warn"
    topDot.className = "dot warn"
    printerText.textContent = "Printing..."
  } else {
    printerDot.className = "dot ok"
    topDot.className = "dot ok"
    printerText.textContent = `Ready${p.usb_vid_pid ? ` (${p.usb_vid_pid})` : ""}`
  }

  const parts: string[] = []
  if (p.device_id_str) parts.push(p.device_id_str)
  if (p.usb_debug) parts.push(`USB: ${p.usb_debug}`)
  detail.textContent = parts.join(" · ")

  renderJobs(data.jobs ?? [])
}

function renderJobs(jobs: PrintJob[]): void {
  const list = $("jobsList")
  list.replaceChildren()
  if (!jobs.length) {
    const empty = document.createElement("div")
    empty.className = "muted micro"
    empty.textContent = "No recent print jobs."
    list.appendChild(empty)
    return
  }

  for (const job of jobs) {
    const item = document.createElement("div")
    item.className = "job-item"

    const meta = document.createElement("div")
    meta.className = "job-meta"

    const nameRow = document.createElement("div")
    nameRow.className = "job-name"
    const opts = [job.paper_size, job.media_type, job.color_mode, `${job.copies}x`]
    if (job.page_set && job.page_set !== "all") opts.push(job.page_set)
    if (job.page_ranges) opts.push(`p.${job.page_ranges}`)
    if (job.output_order === "reverse") opts.push("reverse")
    nameRow.textContent = `${job.filename} `
    const optSpan = document.createElement("span")
    optSpan.className = "muted micro"
    optSpan.textContent = `(${opts.join(" · ")})`
    nameRow.appendChild(optSpan)

    const detailRow = document.createElement("div")
    detailRow.className = "muted micro"
    detailRow.textContent = `${job.detail || "Queued"} · ${(job.bytes_sent || 0).toLocaleString()} bytes`

    meta.append(nameRow, detailRow)

    const right = document.createElement("div")
    right.className = "row-actions"
    const active = job.status === "queued" || job.status === "printing"
    if (active) {
      const cancelBtn = document.createElement("button")
      cancelBtn.type = "button"
      cancelBtn.className = "btn-danger btn-sm"
      cancelBtn.textContent = "Cancel"
      cancelBtn.addEventListener("click", () => void cancelJob(job.job_id))
      right.appendChild(cancelBtn)
    }

    const badge = document.createElement("span")
    badge.className = "job-status"
    badge.style.color =
      job.status === "done"
        ? "var(--ok)"
        : job.status === "error"
          ? "var(--err)"
          : "var(--warn)"
    badge.textContent = job.status
    right.appendChild(badge)

    item.append(meta, right)
    list.appendChild(item)
  }
}

async function refreshStatus(): Promise<boolean> {
  try {
    const res = await apiFetch("/api/status")
    if (res.status === 401) {
      setUnlocked(false)
      return false
    }
    setUnlocked(true)
    if (!res.ok) {
      const err = (await res.json().catch(() => ({}))) as { detail?: string }
      $("bridgeDot").className = "dot warn"
      $("bridgeText").textContent = err.detail || `Relay error (${res.status})`
      return true
    }
    const data = (await res.json()) as RelayStatusPayload
    renderStatus(data)
    return true
  } catch {
    $("bridgeDot").className = "dot"
    $("bridgeText").textContent = "Network Offline"
    return false
  }
}

function getPaperDimensionsPt(paperSize: string): [number, number] {
  switch (paperSize) {
    case "4x6":
    case "4x6.bl":
      return [288, 432]
    case "5x7in":
    case "5x7in.bl":
      return [360, 504]
    case "Letter":
      return [612, 792]
    case "legal":
      return [612, 1008]
    case "A5":
      return [420, 595]
    default:
      return [595.28, 841.89]
  }
}

async function combineImagesToPdf(files: File[], paperSize: string): Promise<Blob> {
  const doc = await PDFDocument.create()
  const [baseW, baseH] = getPaperDimensionsPt(paperSize)

  for (const file of files) {
    const bytes = await file.arrayBuffer()
    const isPng = file.type === "image/png" || file.name.toLowerCase().endsWith(".png")
    const img = isPng ? await doc.embedPng(bytes) : await doc.embedJpg(bytes)
    const landscape = img.width > img.height * 1.15
    const pageW = landscape ? baseH : baseW
    const pageH = landscape ? baseW : baseH
    const margin = paperSize.endsWith(".bl") ? 0 : 14
    const maxW = pageW - margin * 2
    const maxH = pageH - margin * 2
    const scale = Math.min(maxW / img.width, maxH / img.height)
    const drawW = img.width * scale
    const drawH = img.height * scale
    const page = doc.addPage([pageW, pageH])
    page.drawImage(img, {
      x: (pageW - drawW) / 2,
      y: (pageH - drawH) / 2,
      width: drawW,
      height: drawH,
    })
  }
  const pdfBytes = await doc.save()
  const copy = new Uint8Array(pdfBytes.byteLength)
  copy.set(pdfBytes)
  return new Blob([copy.buffer], { type: "application/pdf" })
}

async function handleSelectedFiles(fileList: FileList | null): Promise<void> {
  const files = Array.from(fileList ?? [])
  const preview = $("filePreview")
  const msg = $("printMsg")
  msg.textContent = ""
  msg.className = "feedback"

  if (!files.length) {
    activeUploadBlob = null
    preview.classList.add("hidden")
    return
  }

  const pdfFiles = files.filter(
    (f) => f.type === "application/pdf" || f.name.toLowerCase().endsWith(".pdf"),
  )
  const imgFiles = files.filter((f) => /\.(jpe?g|png)$/i.test(f.name) || f.type.startsWith("image/"))

  if (files.length === 1 && pdfFiles.length === 1) {
    activeUploadBlob = pdfFiles[0]
    activeUploadName = pdfFiles[0].name
    renderPreview("PDF", activeUploadName, activeUploadBlob.size)
    return
  }

  if (files.length === 1 && imgFiles.length === 1) {
    activeUploadBlob = imgFiles[0]
    activeUploadName = imgFiles[0].name
    renderPreview(imgFiles[0], activeUploadName, activeUploadBlob.size)
    return
  }

  if (imgFiles.length === files.length && imgFiles.length > 1) {
    msg.textContent = `Combining ${imgFiles.length} photos into PDF...`
    const paperSize = ($("paperSize") as HTMLSelectElement).value
    activeUploadBlob = await combineImagesToPdf(imgFiles, paperSize)
    activeUploadName = `photos-${imgFiles.length}.pdf`
    msg.textContent = ""
    renderPreview("PDF", `${imgFiles.length} merged photos`, activeUploadBlob.size)
    return
  }

  activeUploadBlob = null
  preview.classList.add("hidden")
  msg.className = "feedback err"
  msg.textContent = "Select one PDF, one image, or multiple JPG/PNG images."
}

function renderPreview(badgeOrFile: string | File, name: string, sizeBytes: number): void {
  const preview = $("filePreview")
  preview.replaceChildren()
  preview.classList.remove("hidden")

  if (typeof badgeOrFile === "string") {
    const badge = document.createElement("div")
    badge.className = "preview-badge"
    badge.textContent = badgeOrFile
    preview.appendChild(badge)
  } else {
    const img = document.createElement("img")
    img.className = "preview-img"
    img.alt = name
    img.src = URL.createObjectURL(badgeOrFile)
    preview.appendChild(img)
  }

  const info = document.createElement("div")
  const title = document.createElement("div")
  title.style.fontWeight = "600"
  title.textContent = name

  const sub = document.createElement("div")
  sub.className = "muted micro"
  const mb = (sizeBytes / (1024 * 1024)).toFixed(2)
  const routeLabel =
    sizeBytes > DIRECT_UPLOAD_THRESHOLD_BYTES ? "Direct HTTPS ticket upload" : "Secure proxy"
  sub.textContent = `${mb} MB · ${routeLabel}`

  info.append(title, sub)
  preview.appendChild(info)
}

async function submitPrint(overridePageSet?: "odd" | "even", overrideOrder?: "normal" | "reverse"): Promise<void> {
  const msg = $("printMsg")
  const btn = $("printBtn") as HTMLButtonElement
  if (!activeUploadBlob) {
    msg.className = "feedback err"
    msg.textContent = "Select a PDF or photo first."
    return
  }

  btn.disabled = true
  msg.className = "feedback"
  msg.textContent = "Preparing print job..."

  const form = new FormData()
  form.append("file", activeUploadBlob, activeUploadName)
  form.append("page_size", ($("paperSize") as HTMLSelectElement).value)
  form.append("media_type", ($("mediaType") as HTMLSelectElement).value)
  form.append("color_mode", ($("colorMode") as HTMLInputElement).value)
  form.append("copies", ($("copiesInput") as HTMLInputElement).value)
  form.append("fit_to_page", ($("fitToPage") as HTMLInputElement).checked ? "true" : "false")

  if (overridePageSet) {
    form.append("page_set", overridePageSet)
    form.append("output_order", overrideOrder ?? "normal")
    form.append("page_ranges", "")
  } else if (activeDuplexMode === "custom") {
    form.append("page_set", ($("pageSet") as HTMLSelectElement).value)
    form.append("output_order", ($("outputOrder") as HTMLSelectElement).value)
    form.append("page_ranges", ($("pageRanges") as HTMLInputElement).value.trim())
  } else {
    form.append("page_set", "all")
    form.append("output_order", "normal")
    form.append("page_ranges", "")
  }

  try {
    let targetUrl = "/api/print"
    let directMode = false

    if (activeUploadBlob.size > DIRECT_UPLOAD_THRESHOLD_BYTES) {
      msg.textContent = "Minting single-use HTTPS upload ticket..."
      const tkRes = await apiFetch("/api/upload-ticket", { method: "POST" })
      const tkData = (await tkRes.json().catch(() => ({}))) as {
        detail?: string
        direct_print_url?: string
        max_upload_bytes?: number
      }
      if (!tkRes.ok || !tkData.direct_print_url) {
        throw new Error(tkData.detail || "Could not obtain upload ticket")
      }
      if (tkData.max_upload_bytes && activeUploadBlob.size > tkData.max_upload_bytes) {
        throw new Error(
          `File exceeds relay max of ${Math.floor(tkData.max_upload_bytes / (1024 * 1024))} MB`,
        )
      }
      targetUrl = tkData.direct_print_url
      directMode = true
      msg.textContent = "Uploading directly over HTTPS..."
    } else {
      msg.textContent = "Uploading print job..."
    }

    const res = directMode
      ? await fetch(targetUrl, { method: "POST", body: form })
      : await apiFetch(targetUrl, { method: "POST", body: form })

    const data = (await res.json().catch(() => ({}))) as { detail?: string; job?: PrintJob }
    if (!res.ok) {
      throw new Error(data.detail || `Upload failed (${res.status})`)
    }

    msg.className = "feedback ok"
    msg.textContent = `Queued ${data.job?.filename ?? activeUploadName}`
    await refreshStatus()
  } catch (err) {
    msg.className = "feedback err"
    msg.textContent = err instanceof Error ? err.message : "Print submission failed"
  } finally {
    btn.disabled = false
  }
}

async function cancelJob(jobId: string): Promise<void> {
  await apiFetch(`/api/jobs/${encodeURIComponent(jobId)}/cancel`, { method: "POST" })
  await refreshStatus()
}

async function triggerMaintenance(endpoint: string, label: string): Promise<void> {
  const msg = $("maintenanceMsg")
  msg.className = "feedback"
  msg.textContent = `${label}...`
  try {
    const res = await apiFetch(endpoint, { method: "POST" })
    const data = (await res.json().catch(() => ({}))) as { detail?: string }
    if (!res.ok) {
      msg.className = "feedback err"
      msg.textContent = data.detail || `${label} failed`
    } else {
      msg.className = "feedback ok"
      msg.textContent = `${label} sent to printer`
      await refreshStatus()
    }
  } catch (err) {
    msg.className = "feedback err"
    msg.textContent = err instanceof Error ? err.message : `${label} failed`
  }
}

function wireControls(): void {
  $("colorSeg").addEventListener("click", (ev) => {
    const btn = (ev.target as HTMLElement).closest("button[data-color]") as HTMLButtonElement | null
    if (!btn) return
    $("colorSeg")
      .querySelectorAll("button")
      .forEach((b) => b.classList.remove("active"))
    btn.classList.add("active")
    ;($("colorMode") as HTMLInputElement).value = btn.dataset.color ?? "color"
  })

  const updateCopies = (delta: number) => {
    const input = $("copiesInput") as HTMLInputElement
    const next = Math.max(1, Math.min(20, Number(input.value || "1") + delta))
    input.value = String(next)
    $("copiesDisplay").textContent = String(next)
  }
  $("copiesMinus").addEventListener("click", () => updateCopies(-1))
  $("copiesPlus").addEventListener("click", () => updateCopies(1))

  $("duplexModeSeg").addEventListener("click", (ev) => {
    const btn = (ev.target as HTMLElement).closest("button[data-mode]") as HTMLButtonElement | null
    if (!btn) return
    activeDuplexMode = (btn.dataset.mode as "single" | "duplex" | "custom") ?? "single"
    $("duplexModeSeg")
      .querySelectorAll("button")
      .forEach((b) => b.classList.remove("active"))
    btn.classList.add("active")
    $("duplexWizardCard").classList.toggle("hidden", activeDuplexMode !== "duplex")
    $("customPagesCard").classList.toggle("hidden", activeDuplexMode !== "custom")
    $("printBtn").classList.toggle("hidden", activeDuplexMode === "duplex")
  })

  $("printOddBtn").addEventListener("click", () => void submitPrint("odd", "normal"))
  $("printEvenBtn").addEventListener("click", () => void submitPrint("even", "normal"))

  const dz = $("dropzone")
  const fileInput = $("fileInput") as HTMLInputElement
  dz.addEventListener("dragover", (ev) => {
    ev.preventDefault()
    dz.classList.add("dragover")
  })
  dz.addEventListener("dragleave", () => dz.classList.remove("dragover"))
  dz.addEventListener("drop", (ev) => {
    ev.preventDefault()
    dz.classList.remove("dragover")
    if (ev.dataTransfer?.files?.length) {
      void handleSelectedFiles(ev.dataTransfer.files)
    }
  })
  fileInput.addEventListener("change", () => void handleSelectedFiles(fileInput.files))

  $("printForm").addEventListener("submit", (ev) => {
    ev.preventDefault()
    void submitPrint()
  })

  $("refreshBtn").addEventListener("click", () => void refreshStatus())
  $("softResetBtn").addEventListener("click", () =>
    void triggerMaintenance("/api/printer/reset", "Soft Reset"),
  )
  $("nozzleCheckBtn").addEventListener("click", () =>
    void triggerMaintenance("/api/printer/nozzle-check", "Canon Nozzle Check"),
  )
}

function wireAuth(): void {
  $("loginForm").addEventListener("submit", async (ev) => {
    ev.preventDefault()
    showNotice("")
    const pwInput = $("loginPassword") as HTMLInputElement
    const btn = $("loginBtn") as HTMLButtonElement
    const password = pwInput.value
    if (!password) return

    btn.disabled = true
    try {
      const res = await apiFetch("/api/login", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ password }),
      })
      const data = (await res.json().catch(() => ({}))) as { detail?: string }
      if (!res.ok) {
        showNotice(data.detail || "Incorrect password")
        pwInput.select()
        return
      }
      pwInput.value = ""
      await refreshStatus()
    } catch {
      showNotice("Could not reach server")
    } finally {
      btn.disabled = false
    }
  })

  $("logoutBtn").addEventListener("click", async () => {
    await apiFetch("/api/logout", { method: "POST" }).catch(() => {})
    setUnlocked(false)
    showNotice("")
    ;($("loginPassword") as HTMLInputElement).focus()
  })
}

wireControls()
wireAuth()
void refreshStatus()
