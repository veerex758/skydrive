export type CodeRunLanguage = "javascript" | "python";

export type CodeRunFile = {
  path: string;
  content: string;
};

export type CodeRunRequest = {
  schema: "spacedrive.code-run.v1";
  approved: true;
  language: CodeRunLanguage;
  entrypoint: string;
  files: CodeRunFile[];
};

export type CodeRunValidation =
  | { valid: true; request: CodeRunRequest }
  | { valid: false; code: string; message: string };

export const CODE_RUN_LIMITS = {
  maxFiles: 20,
  maxFileBytes: 16 * 1024,
  maxTotalBytes: 80 * 1024,
  maxPathLength: 120,
  maxBodyBytes: 112 * 1024,
  maxOutputBytes: 8 * 1024,
} as const;

const ALLOWED_EXTENSIONS: Record<CodeRunLanguage, ReadonlySet<string>> = {
  javascript: new Set([".js", ".mjs", ".cjs", ".json", ".txt", ".md", ".csv"]),
  python: new Set([".py", ".json", ".txt", ".md", ".csv"]),
};

const BLOCKED_SEGMENTS = new Set([
  ".git",
  ".env",
  ".venv",
  "node_modules",
  "__pycache__",
  ".npm",
  ".ssh",
]);

const BLOCKED_FILES = new Set([
  "package.json",
  "package-lock.json",
  "npm-shrinkwrap.json",
  "requirements.txt",
  "pip.conf",
  ".npmrc",
  ".env",
]);

function invalid(code: string, message: string): CodeRunValidation {
  return { valid: false, code, message };
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

function isSafeRelativePath(value: string): boolean {
  if (
    !value ||
    value.length > CODE_RUN_LIMITS.maxPathLength ||
    value.startsWith("/") ||
    value.includes("\\") ||
    value.includes("\0") ||
    value.includes(":")
  ) {
    return false;
  }

  const segments = value.split("/");
  if (segments.length > 6) return false;

  return segments.every((segment) =>
    segment.length > 0 &&
    segment !== "." &&
    segment !== ".." &&
    !segment.startsWith(".") &&
    /^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$/.test(segment) &&
    !BLOCKED_SEGMENTS.has(segment.toLowerCase())
  ) && !BLOCKED_FILES.has(segments.at(-1)?.toLowerCase() ?? "");
}

export function validateCodeRunRequest(input: unknown): CodeRunValidation {
  if (!isRecord(input) || input.schema !== "spacedrive.code-run.v1") {
    return invalid("unsupported_schema", "Use the spacedrive.code-run.v1 request schema.");
  }
  if (input.approved !== true) {
    return invalid("approval_required", "Explicit approval is required before remote code execution.");
  }
  if (input.language !== "javascript" && input.language !== "python") {
    return invalid("unsupported_language", "Only JavaScript and Python runtimes are supported.");
  }
  if (!Array.isArray(input.files) || input.files.length < 1 || input.files.length > CODE_RUN_LIMITS.maxFiles) {
    return invalid("invalid_file_count", "Provide between 1 and 20 source files.");
  }
  if (typeof input.entrypoint !== "string" || !isSafeRelativePath(input.entrypoint)) {
    return invalid("invalid_entrypoint", "The entry point must be a safe relative file path.");
  }

  const seen = new Set<string>();
  const files: CodeRunFile[] = [];
  let totalBytes = 0;

  for (const rawFile of input.files) {
    if (!isRecord(rawFile) || typeof rawFile.path !== "string" || typeof rawFile.content !== "string") {
      return invalid("invalid_file", "Each file must contain a path and UTF-8 text content.");
    }
    if (!isSafeRelativePath(rawFile.path)) {
      return invalid("unsafe_path", "A source file path is invalid or attempts to escape the workspace.");
    }

    const canonicalPath = rawFile.path.toLowerCase();
    if (seen.has(canonicalPath)) {
      return invalid("duplicate_path", "Source file paths must be unique.");
    }
    seen.add(canonicalPath);

    if (rawFile.content.includes("\0")) {
      return invalid("invalid_file_content", "Source files cannot contain NUL characters.");
    }

    const bytes = Buffer.byteLength(rawFile.content, "utf8");
    if (bytes > CODE_RUN_LIMITS.maxFileBytes) {
      return invalid("file_too_large", "Each source file is limited to 16 KiB.");
    }
    totalBytes += bytes;
    if (totalBytes > CODE_RUN_LIMITS.maxTotalBytes) {
      return invalid("workspace_too_large", "The entire source workspace is limited to 80 KiB.");
    }

    const extension = rawFile.path.slice(rawFile.path.lastIndexOf(".")).toLowerCase();
    if (!ALLOWED_EXTENSIONS[input.language].has(extension)) {
      return invalid("invalid_file_extension", "A file extension is not allowed for this runtime.");
    }
    files.push({ path: rawFile.path, content: rawFile.content });
  }

  if (!seen.has(input.entrypoint.toLowerCase())) {
    return invalid("entrypoint_missing", "The entry point must be included in the uploaded files.");
  }
  const entryExtension = input.entrypoint.slice(input.entrypoint.lastIndexOf(".")).toLowerCase();
  const executableExtensions = input.language === "javascript"
    ? new Set([".js", ".mjs", ".cjs"])
    : new Set([".py"]);
  if (!executableExtensions.has(entryExtension)) {
    return invalid("invalid_entrypoint_extension", "The entry point extension does not match the selected runtime.");
  }

  return {
    valid: true,
    request: {
      schema: "spacedrive.code-run.v1",
      approved: true,
      language: input.language,
      entrypoint: input.entrypoint,
      files,
    },
  };
}
