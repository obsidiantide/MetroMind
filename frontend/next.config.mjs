/** @type {import('next').NextConfig} */
const nextConfig =
  process.env.NEXT_PUBLIC_DEMO === "1"
    // Static demo without a backend (see lib/demo.ts): plain files any static host can serve.
    ? { output: "export", basePath: process.env.NEXT_PUBLIC_BASE_PATH || undefined }
    : { output: "standalone" };
export default nextConfig;
