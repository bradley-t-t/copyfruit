import { RoomService } from "./services/rooms/RoomService.js"

export { RoomService }

// A group's room is named by a hash of its secret, and a setup window's room by four digits of its code.
const ADDRESS = /^\/v1\/(group\/[0-9a-f]{64}|code\/[0-9]{4})\/(host|guest|answer)$/

export default {
  async fetch(request, env) {
    const { pathname } = new URL(request.url)
    if (pathname === "/") return new Response("Copyfruit relay")
    const found = ADDRESS.exec(pathname)
    if (!found) return new Response("Not found", { status: 404 })
    if (request.headers.get("Upgrade")?.toLowerCase() !== "websocket") return new Response("Expected a WebSocket", { status: 426 })
    const [, room, role] = found
    const caller = request.headers.get("CF-Connecting-IP") ?? ""
    const isGuess = room.startsWith("code/") && role === "guest"
    const { success } = await (isGuess ? env.CODES : env.CONNECTIONS).limit({ key: caller })
    if (!success) return new Response("Too many connections", { status: 429 })
    return env.ROOMS.get(env.ROOMS.idFromName(room)).fetch(request)
  },
}
