import JSZip from "jszip"
import * as pdfjsLib from "pdfjs-dist"
import pdfWorkerUrl from "pdfjs-dist/build/pdf.worker.min.mjs?url"
import { PDFDocument } from "pdf-lib"

pdfjsLib.GlobalWorkerOptions.workerSrc = pdfWorkerUrl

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
  cached_doc_id?: string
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
    busy?: boolean
    printer_state?: { state?: string; detail?: string; support_code?: string }
  }
  jobs: PrintJob[]
}

const DIRECT_UPLOAD_THRESHOLD_BYTES = 4 * 1024 * 1024

let activeUploadBlob: File | Blob | null = null
let activeUploadName = ""
let activeCachedDocId = ""
let activeDuplexMode: "single" | "duplex" | "custom" = "single"
let pollHandle: number | null = null
let activeObjectUrl: string | null = null
let activePdfTask: pdfjsLib.PDFDocumentLoadingTask | null = null
let activePdfDoc: pdfjsLib.PDFDocumentProxy | null = null
let activePdfPage = 1
let activePdfTotal = 0
let cachedMultiImages: File[] = []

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
  } else if (p.busy) {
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

function formatBytes(bytes: number): string {
  if (!bytes || bytes <= 0) return "0 B"
  if (bytes >= 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(2)} MB`
  if (bytes >= 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${bytes} B`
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
    detailRow.textContent = `${job.detail || "Queued"} · ${formatBytes(job.bytes_sent || 0)}`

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

async function refreshStatus(probeDevice = false): Promise<boolean> {
  try {
    const res = await apiFetch(probeDevice ? "/api/status?probe=1" : "/api/status")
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
    clearSelectedFile()
    return
  }

  cachedMultiImages = []
  activeCachedDocId = ""
  const pdfFiles = files.filter(
    (f) => f.type === "application/pdf" || f.name.toLowerCase().endsWith(".pdf"),
  )
  const docFiles = files.filter((f) =>
    /\.(docx?|odt|rtf|txt|md|csv)$/i.test(f.name) ||
    [
      "application/msword",
      "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
      "application/vnd.oasis.opendocument.text",
      "application/rtf",
      "text/rtf",
      "text/plain",
      "text/markdown",
      "text/csv",
    ].includes(f.type.toLowerCase()),
  )
  const imgFiles = files.filter((f) => /\.(jpe?g|png)$/i.test(f.name) || f.type.startsWith("image/"))

  if (files.length === 1 && pdfFiles.length === 1) {
    activeUploadBlob = pdfFiles[0]
    activeUploadName = pdfFiles[0].name
    renderPreview("PDF", activeUploadName, activeUploadBlob.size)
    await showPdfPreview(pdfFiles[0])
    return
  }

  if (files.length === 1 && docFiles.length === 1) {
    activeUploadBlob = docFiles[0]
    activeUploadName = docFiles[0].name
    const extBadge = activeUploadName.split(".").pop()?.toUpperCase().slice(0, 4) || "DOC"
    renderPreview(extBadge, activeUploadName, activeUploadBlob.size)
    await showDocumentPreview(docFiles[0])
    return
  }

  if (files.length === 1 && imgFiles.length === 1) {
    activeUploadBlob = imgFiles[0]
    activeUploadName = imgFiles[0].name
    renderPreview(imgFiles[0], activeUploadName, activeUploadBlob.size)
    showImagePreview(imgFiles[0])
    return
  }

  if (imgFiles.length === files.length && imgFiles.length > 1) {
    msg.textContent = `Combining ${imgFiles.length} photos into PDF...`
    cachedMultiImages = imgFiles
    const paperSize = ($("paperSize") as HTMLSelectElement).value
    activeUploadBlob = await combineImagesToPdf(imgFiles, paperSize)
    activeUploadName = `photos-${imgFiles.length}.pdf`
    msg.textContent = ""
    renderPreview("PDF", `${imgFiles.length} merged photos`, activeUploadBlob.size)
    await showPdfPreview(activeUploadBlob)
    return
  }

  clearSelectedFile()
  msg.className = "feedback err"
  msg.textContent = "Select one PDF/Word/Text document, one photo, or multiple JPG/PNG photos."
}

function resetPreviewState(): void {
  if (activeObjectUrl) {
    URL.revokeObjectURL(activeObjectUrl)
    activeObjectUrl = null
  }
  if (activePdfTask) {
    void activePdfTask.destroy()
    activePdfTask = null
  }
  activePdfDoc = null
  activePdfPage = 1
  activePdfTotal = 0
  $("viewerNav").classList.add("hidden")
  $("viewerStage").replaceChildren()
  $("viewerCard").classList.add("hidden")
}

function clearSelectedFile(): void {
  activeUploadBlob = null
  activeUploadName = ""
  activeCachedDocId = ""
  cachedMultiImages = []
  ;($("fileInput") as HTMLInputElement).value = ""
  $("filePreview").replaceChildren()
  $("filePreview").classList.add("hidden")
  resetPreviewState()
  const msg = $("printMsg")
  msg.textContent = ""
  msg.className = "feedback"
}

function renderPreview(badgeOrFile: string | File, name: string, sizeBytes: number): void {
  resetPreviewState()
  const preview = $("filePreview")
  preview.replaceChildren()
  preview.classList.remove("hidden")

  if (typeof badgeOrFile === "string") {
    const badge = document.createElement("div")
    badge.className = "preview-badge"
    badge.textContent = badgeOrFile
    preview.appendChild(badge)
  } else {
    activeObjectUrl = URL.createObjectURL(badgeOrFile)
    const img = document.createElement("img")
    img.className = "preview-img"
    img.alt = name
    img.src = activeObjectUrl
    preview.appendChild(img)
  }

  const info = document.createElement("div")
  info.className = "preview-info"
  const title = document.createElement("div")
  title.className = "preview-title"
  title.textContent = name

  const sub = document.createElement("div")
  sub.className = "muted micro"
  const mb = (sizeBytes / (1024 * 1024)).toFixed(2)
  const routeLabel =
    sizeBytes > DIRECT_UPLOAD_THRESHOLD_BYTES ? "Direct HTTPS ticket upload" : "Secure proxy"
  sub.textContent = `${mb} MB · ${routeLabel}`

  info.append(title, sub)
  preview.appendChild(info)

  const clearBtn = document.createElement("button")
  clearBtn.type = "button"
  clearBtn.className = "btn-danger btn-sm"
  clearBtn.textContent = "Remove"
  clearBtn.addEventListener("click", (ev) => {
    ev.preventDefault()
    ev.stopPropagation()
    clearSelectedFile()
  })
  preview.appendChild(clearBtn)
}

function showImagePreview(file: File): void {
  const stage = $("viewerStage")
  stage.replaceChildren()
  const img = document.createElement("img")
  img.className = "viewer-photo"
  img.alt = file.name
  img.src = activeObjectUrl ?? URL.createObjectURL(file)
  stage.appendChild(img)
  $("viewerTitle").textContent = "Photo Preview"
  $("viewerNav").classList.add("hidden")
  $("viewerCard").classList.remove("hidden")
}

async function showPdfPreview(blob: Blob): Promise<void> {
  const stage = $("viewerStage")
  stage.replaceChildren()
  $("viewerCard").classList.remove("hidden")
  $("viewerTitle").textContent = "Loading PDF preview..."
  try {
    const data = new Uint8Array(await blob.arrayBuffer())
    activePdfTask = pdfjsLib.getDocument({ data })
    activePdfDoc = await activePdfTask.promise
    activePdfTotal = activePdfDoc.numPages
    activePdfPage = 1
    await renderPdfPage(activePdfPage)
  } catch {
    $("viewerTitle").textContent = "PDF Preview"
    const note = document.createElement("div")
    note.className = "muted micro"
    note.textContent = "Ready to print (in-browser canvas preview unavailable for this PDF)."
    stage.appendChild(note)
  }
}

async function renderPdfPage(pageNum: number): Promise<void> {
  if (!activePdfDoc) return
  activePdfPage = Math.max(1, Math.min(activePdfTotal, pageNum))
  const page = await activePdfDoc.getPage(activePdfPage)
  const baseViewport = page.getViewport({ scale: 1 })
  const stage = $("viewerStage")
  const maxWidth = Math.max(260, Math.min(620, stage.clientWidth - 28 || 520))
  const scale = (maxWidth / baseViewport.width) * Math.min(window.devicePixelRatio || 1, 2)
  const viewport = page.getViewport({ scale })

  const canvas = document.createElement("canvas")
  canvas.className = "viewer-canvas"
  canvas.width = Math.ceil(viewport.width)
  canvas.height = Math.ceil(viewport.height)
  const ctx = canvas.getContext("2d")
  if (ctx) {
    await page.render({ canvas, canvasContext: ctx, viewport }).promise
  }

  stage.replaceChildren(canvas)
  $("viewerTitle").textContent = `PDF Preview · ${activePdfTotal} page${activePdfTotal === 1 ? "" : "s"}`
  $("pageCounter").textContent = `${activePdfPage} / ${activePdfTotal}`
  $("viewerNav").classList.toggle("hidden", activePdfTotal <= 1)
  ;($("prevPageBtn") as HTMLButtonElement).disabled = activePdfPage <= 1
  ;($("nextPageBtn") as HTMLButtonElement).disabled = activePdfPage >= activePdfTotal
}

function stripRtfText(raw: string): string {
  let out = ""
  let depth = 0
  let skipDepth = -1
  const skip = new Set(["fonttbl", "colortbl", "stylesheet", "info", "pict", "object", "header", "footer"])
  for (let i = 0; i < raw.length; i++) {
    const ch = raw[i]
    if (ch === "{") {
      depth++
    } else if (ch === "}") {
      if (depth === skipDepth) skipDepth = -1
      depth = Math.max(0, depth - 1)
    } else if (ch === "\\") {
      i++
      if (i >= raw.length) break
      const next = raw[i]
      if (next === "'" && i + 2 < raw.length) {
        const hex = Number.parseInt(raw.slice(i + 1, i + 3), 16)
        if (!Number.isNaN(hex) && skipDepth < 0) out += String.fromCharCode(hex)
        i += 2
      } else if (!/[a-zA-Z]/.test(next)) {
        if (skipDepth < 0 && (next === "\\" || next === "{" || next === "}")) out += next
      } else {
        const start = i
        while (i < raw.length && /[a-zA-Z]/.test(raw[i])) i++
        const word = raw.slice(start, i)
        while (i < raw.length && /[0-9-]/.test(raw[i])) i++
        if (raw[i] !== " ") i--
        if (skip.has(word) && skipDepth < 0) {
          skipDepth = depth
        } else if (skipDepth < 0) {
          if (word === "par" || word === "line") out += "\n"
          else if (word === "tab") out += "    "
        }
      }
    } else if (ch !== "\r" && ch !== "\n" && skipDepth < 0) {
      out += ch
    }
  }
  return out
}

async function showDocumentPreview(file: File): Promise<void> {
  const stage = $("viewerStage")
  stage.replaceChildren()
  $("viewerNav").classList.add("hidden")
  $("viewerCard").classList.remove("hidden")
  const ext = file.name.split(".").pop()?.toLowerCase() ?? ""
  $("viewerTitle").textContent = "Document Preview (converts cleanly on print)"

  const sheet = document.createElement("div")
  sheet.className = "doc-sheet"

  try {
    if (ext === "docx" || ext === "odt") {
      const zip = await JSZip.loadAsync(await file.arrayBuffer())
      if (ext === "docx" && zip.file("word/document.xml")) {
        const xmlText = await zip.file("word/document.xml")!.async("string")
        const dom = new DOMParser().parseFromString(xmlText, "application/xml")
        const body = dom.getElementsByTagName("*")[0]
        const paras = Array.from(body?.getElementsByTagName("*") ?? []).filter(
          (el) => el.localName === "p" || el.localName === "tbl",
        )
        let renderedCount = 0
        for (const node of paras) {
          if (renderedCount > 120) break
          if (node.localName === "tbl") {
            const tbl = document.createElement("table")
            for (const tr of Array.from(node.children).filter((c) => c.localName === "tr")) {
              const rowEl = document.createElement("tr")
              for (const tc of Array.from(tr.children).filter((c) => c.localName === "tc")) {
                const td = document.createElement("td")
                td.textContent = tc.textContent?.trim() ?? ""
                rowEl.appendChild(td)
              }
              tbl.appendChild(rowEl)
            }
            sheet.appendChild(tbl)
            renderedCount++
          } else if (node.parentElement?.localName !== "tc") {
            const text = Array.from(node.getElementsByTagName("*"))
              .filter((x) => x.localName === "t")
              .map((x) => x.textContent ?? "")
              .join("")
              .trim()
            if (!text) continue
            const styleEl = Array.from(node.getElementsByTagName("*")).find((x) => x.localName === "pStyle")
            const styleVal = styleEl?.getAttribute("w:val") ?? styleEl?.getAttribute("val") ?? ""
            const el = document.createElement(/Heading1|Title/i.test(styleVal) ? "h3" : /Heading/i.test(styleVal) ? "h4" : "p")
            el.textContent = text
            sheet.appendChild(el)
            renderedCount++
          }
        }
        if (!sheet.childElementCount) {
          const p = document.createElement("p")
          p.textContent = "(Word document ready for LibreOffice PDF conversion on print)"
          sheet.appendChild(p)
        }
        stage.appendChild(sheet)
        return
      }
      if (ext === "odt" && zip.file("content.xml")) {
        const xmlText = await zip.file("content.xml")!.async("string")
        const dom = new DOMParser().parseFromString(xmlText, "application/xml")
        const blocks = Array.from(dom.getElementsByTagName("*")).filter(
          (el) => el.localName === "h" || el.localName === "p",
        )
        for (const node of blocks.slice(0, 120)) {
          const t = node.textContent?.trim() ?? ""
          if (!t) continue
          const el = document.createElement(node.localName === "h" ? "h3" : "p")
          el.textContent = t
          sheet.appendChild(el)
        }
        stage.appendChild(sheet)
        return
      }
    }

    if (ext === "rtf") {
      const p = document.createElement("p")
      p.textContent = stripRtfText(await file.text()).slice(0, 12000) || "(RTF document)"
      sheet.appendChild(p)
      stage.appendChild(sheet)
      return
    }

    if (ext === "doc") {
      const p = document.createElement("p")
      p.textContent = `Legacy Word file "${file.name}" (${(file.size / 1024).toFixed(1)} KB) — automatically converted via LibreOffice Writer on the relay before printing.`
      sheet.appendChild(p)
      stage.appendChild(sheet)
      return
    }

    // .txt / .md / .csv
    const p = document.createElement("p")
    p.textContent = (await file.text()).slice(0, 20000)
    sheet.appendChild(p)
    stage.appendChild(sheet)
  } catch {
    const p = document.createElement("p")
    p.textContent = `Ready to print "${file.name}" — converts cleanly to PDF on the relay.`
    sheet.appendChild(p)
    stage.appendChild(sheet)
  }
}

async function submitPrint(overridePageSet?: "odd" | "even", overrideOrder?: "normal" | "reverse"): Promise<void> {
  const msg = $("printMsg")
  const submitBtns = ["printBtn", "printOddBtn", "printEvenBtn"].map((id) => $(id) as HTMLButtonElement)
  if (!activeUploadBlob) {
    msg.className = "feedback err"
    msg.textContent = "Select a PDF or photo first."
    return
  }

  for (const b of submitBtns) b.disabled = true
  msg.className = "feedback"
  msg.textContent = "Preparing print job..."

  const pageSize = ($("paperSize") as HTMLSelectElement).value
  const mediaType = ($("mediaType") as HTMLSelectElement).value
  const colorMode = ($("colorMode") as HTMLInputElement).value
  const copies = Number(($("copiesInput") as HTMLInputElement).value || "1")
  const fitToPage = ($("fitToPage") as HTMLInputElement).checked

  let pageSet = "all"
  let outputOrder = "normal"
  let pageRanges = ""
  if (overridePageSet) {
    pageSet = overridePageSet
    outputOrder = overrideOrder ?? "normal"
  } else if (activeDuplexMode === "custom") {
    pageSet = ($("pageSet") as HTMLSelectElement).value
    outputOrder = ($("outputOrder") as HTMLSelectElement).value
    pageRanges = ($("pageRanges") as HTMLInputElement).value.trim()
  }

  try {
    let res: Response | null = null
    let reusedCache = false

    if (activeCachedDocId) {
      msg.textContent = "Reusing converted file on relay (instant queue)..."
      const cachedRes = await apiFetch("/api/print/cached", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          doc_id: activeCachedDocId,
          page_size: pageSize,
          media_type: mediaType,
          color_mode: colorMode,
          copies,
          page_set: pageSet,
          page_ranges: pageRanges,
          output_order: outputOrder,
          fit_to_page: fitToPage,
        }),
      })
      if (cachedRes.status === 404) {
        activeCachedDocId = ""
      } else {
        res = cachedRes
        reusedCache = true
      }
    }

    if (!res) {
      const form = new FormData()
      form.append("file", activeUploadBlob, activeUploadName)
      form.append("page_size", pageSize)
      form.append("media_type", mediaType)
      form.append("color_mode", colorMode)
      form.append("copies", String(copies))
      form.append("fit_to_page", fitToPage ? "true" : "false")
      form.append("page_set", pageSet)
      form.append("output_order", outputOrder)
      form.append("page_ranges", pageRanges)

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

      res = directMode
        ? await fetch(targetUrl, { method: "POST", body: form })
        : await apiFetch(targetUrl, { method: "POST", body: form })
    }

    const data = (await res.json().catch(() => ({}))) as { detail?: string; job?: PrintJob }
    if (!res.ok) {
      throw new Error(data.detail || `Upload failed (${res.status})`)
    }

    if (data.job?.cached_doc_id) {
      activeCachedDocId = data.job.cached_doc_id
    }
    msg.className = "feedback ok"
    msg.textContent = reusedCache
      ? `Queued ${data.job?.filename ?? activeUploadName} (cached · no re-upload)`
      : `Queued ${data.job?.filename ?? activeUploadName}`
    await refreshStatus()
  } catch (err) {
    msg.className = "feedback err"
    msg.textContent = err instanceof Error ? err.message : "Print submission failed"
  } finally {
    for (const b of submitBtns) b.disabled = false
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

  $("prevPageBtn").addEventListener("click", () => {
    if (activePdfPage > 1) void renderPdfPage(activePdfPage - 1)
  })
  $("nextPageBtn").addEventListener("click", () => {
    if (activePdfPage < activePdfTotal) void renderPdfPage(activePdfPage + 1)
  })
  $("paperSize").addEventListener("change", async () => {
    if (cachedMultiImages.length > 1) {
      activeCachedDocId = ""
      const paperSize = ($("paperSize") as HTMLSelectElement).value
      activeUploadBlob = await combineImagesToPdf(cachedMultiImages, paperSize)
      activeUploadName = `photos-${cachedMultiImages.length}.pdf`
      renderPreview("PDF", `${cachedMultiImages.length} merged photos`, activeUploadBlob.size)
      await showPdfPreview(activeUploadBlob)
    }
  })

  $("printForm").addEventListener("submit", (ev) => {
    ev.preventDefault()
    void submitPrint()
  })

  $("refreshBtn").addEventListener("click", async () => {
    const btn = $("refreshBtn") as HTMLButtonElement
    const msg = $("maintenanceMsg")
    btn.disabled = true
    btn.textContent = "Refreshing..."
    try {
      const ok = await refreshStatus(true)
      msg.className = ok ? "feedback ok" : "feedback err"
      msg.textContent = ok ? "Printer status refreshed" : "Could not reach relay"
    } finally {
      btn.disabled = false
      btn.textContent = "Refresh"
    }
  })
  $("softResetBtn").addEventListener("click", () =>
    void triggerMaintenance("/api/printer/reset", "Soft Reset"),
  )
  $("nozzleCheckBtn").addEventListener("click", () =>
    void triggerMaintenance("/api/printer/nozzle-check", "Canon Nozzle Check"),
  )
  $("clearJobsBtn").addEventListener("click", async () => {
    await apiFetch("/api/jobs/clear", { method: "POST" }).catch(() => {})
    await refreshStatus()
  })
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
