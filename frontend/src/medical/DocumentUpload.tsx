import { useEffect, useRef, useState, type DragEvent, type FormEvent } from "react";
import { UploadCloud } from "lucide-react";
import { api, message } from "../account/client";
import { fileSize, label, root, useMedicalAction, useMedicalQuery, type Document } from "./client";

type Limits = { maxBytes: number; types: string[] };

export function DocumentUpload({ recordId }: { recordId: string }) {
  const limits = useMedicalQuery<Limits>(root + "/upload-limits");
  const [file, choose] = useState<File>();
  const [preview, setPreview] = useState("");
  const [error, setError] = useState("");
  const [progress, setProgress] = useState(0);
  const [cancelled, setCancelled] = useState(false);
  const abort = useRef<AbortController | undefined>(undefined);
  const input = useRef<HTMLInputElement>(null);
  const upload = useMedicalAction(async (selected: File) => {
    const controller = new AbortController();
    abort.current = controller;
    const body = new FormData();
    body.append("file", selected);
    try {
      return (await api.post<Document>(root + "/" + recordId + "/documents", body, {
        signal: controller.signal,
        onUploadProgress: info => setProgress(info.progress ? Math.round(info.progress * 100) : 0),
      })).data;
    } finally {
      abort.current = undefined;
    }
  }, () => {
    choose(undefined);
    if (input.current) input.current.value = "";
  });

  useEffect(() => {
    if (!file || !["image/jpeg", "image/png"].includes(file.type)) return;
    const url = URL.createObjectURL(file);
    setPreview(url);
    return () => { URL.revokeObjectURL(url); setPreview(""); };
  }, [file]);
  useEffect(() => () => abort.current?.abort(), []);

  function select(candidate?: File) {
    upload.reset();
    setCancelled(false);
    setProgress(0);
    setError("");
    choose(undefined);
    if (!candidate) return;
    if (!candidate.size) return setError("Choose a non-empty document.");
    if (limits.data && candidate.size > limits.data.maxBytes) return setError("The file exceeds the upload size limit.");
    if (!/\.(pdf|jpe?g|png)$/i.test(candidate.name) || (candidate.type && limits.data && !limits.data.types.includes(candidate.type)))
      return setError("Choose a PDF, JPEG or PNG document.");
    choose(candidate);
  }

  function drop(event: DragEvent) {
    event.preventDefault();
    if (!upload.isPending) select(event.dataTransfer.files[0]);
  }

  function submit(event: FormEvent) {
    event.preventDefault();
    if (file && !upload.isPending) upload.mutate(file);
  }

  return <form onSubmit={submit} aria-label="Upload supporting document">
    <div className="medical-drop" onDragOver={event => event.preventDefault()} onDrop={drop}>
      <span className="metric-icon"><UploadCloud size={22} aria-hidden="true" /></span>
      <label>Choose a medical document
        <input ref={input} type="file" accept="application/pdf,image/jpeg,image/png,.pdf,.jpeg,.jpg,.png"
          onChange={event => select(event.target.files?.[0])} disabled={upload.isPending} />
      </label>
      <p>Drop a PDF, JPEG or PNG here{limits.data ? " · Up to " + fileSize(limits.data.maxBytes) : ""}.</p>
    </div>
    {file && <p>{file.name} · {fileSize(file.size)}</p>}
    {preview && <img className="medical-preview" src={preview} alt="Selected image preview" />}
    {upload.isPending && <>
      <p role="status">{progress === 100 ? "Processing and checking the document…" : "Uploading document…"}</p>
      <progress aria-label="Upload progress" max={100} value={progress} />
      <button type="button" onClick={() => { setCancelled(true); abort.current?.abort(); }}>Cancel upload</button>
    </>}
    {cancelled && <p role="status">Upload cancelled. Refresh the record to check its latest status.</p>}
    {upload.data && <p role="status">
      {upload.data.status === "AVAILABLE" ? "Document available." : "Document " + label(upload.data.status).toLowerCase() + "."}
      {upload.data.scanStatus === "DEVELOPMENT_BYPASS" && " Development validation only."}
    </p>}
    {(error || limits.isError || (upload.isError && !cancelled)) &&
      <p role="alert">{error || message(upload.error ?? limits.error)}</p>}
    <button className="button button-primary" type="submit" disabled={!file || !limits.data || upload.isPending}>Upload document</button>
  </form>;
}
