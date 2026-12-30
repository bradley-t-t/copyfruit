import { DurableObject } from "cloudflare:workers"

const MAX_GUESTS = 32
const MAX_MESSAGE_BYTES = 128 * 1024
const HOST = "host"

/// One meeting place. The host waits here on a connection of its own. For each guest it is told a
/// ticket, opens one more connection with it, and the room then passes messages between those two
/// as they are. The devices encrypt them, so the room cannot read any. All state is on the
/// connections themselves, because the room is unloaded whenever nothing passes.
export class RoomService extends DurableObject {
  async fetch(request) {
    const url = new URL(request.url)
    const role = url.pathname.split("/").at(-1)
    const isCode = url.pathname.startsWith("/v1/code/")
    if (role === "host") return this.#addHost(isCode)
    if (role === "guest") return this.#addGuest(isCode)
    return this.#addAnswer(url.searchParams.get("ticket") ?? "")
  }

  /// A hub that comes back takes the place of its old connection, which may not be known to be dead
  /// yet, and so are the ones it answered on. Two setup windows must never share a code's digits.
  #addHost(isCode) {
    const older = this.#hosts()
    if (isCode && older.length > 0) return new Response("Taken", { status: 409 })
    for (const socket of older) drop(socket, "replaced")
    const waiting = []
    for (const guest of this.ctx.getWebSockets("guest")) {
      const { ticket, isOpen } = guest.deserializeAttachment()
      if (isOpen) this.#end(ticket)
      else waiting.push(ticket)
    }
    const { response, socket } = this.#accept([HOST], { role: HOST })
    for (const ticket of waiting) socket.send(`guest ${ticket}`)
    return response
  }

  /// A device waits for its hub, so it need not keep asking. Nobody waits for a setup window.
  #addGuest(isCode) {
    const [host] = this.#hosts()
    if (isCode && !host) return new Response("Nobody here", { status: 410 })
    if (this.ctx.getWebSockets("guest").length >= MAX_GUESTS) return new Response("Full", { status: 503 })
    const ticket = crypto.randomUUID()
    const { response } = this.#accept(["guest", ticket], { role: "guest", ticket, isOpen: false })
    if (host) send(host, `guest ${ticket}`)
    return response
  }

  #addAnswer(ticket) {
    const [guest] = ticket ? this.ctx.getWebSockets(ticket) : []
    const held = guest?.deserializeAttachment()
    if (held?.role !== "guest" || held.isOpen) return new Response("Gone", { status: 404 })
    guest.serializeAttachment({ ...held, isOpen: true })
    const { response, socket } = this.#accept([ticket], { role: "answer", ticket, isOpen: true })
    send(guest, "open")
    send(socket, "open")
    return response
  }

  #hosts() {
    return this.ctx.getWebSockets(HOST).filter((socket) => socket.readyState === WebSocket.OPEN)
  }

  #accept(tags, held) {
    const [client, socket] = Object.values(new WebSocketPair())
    this.ctx.acceptWebSocket(socket, tags)
    socket.serializeAttachment(held)
    return { response: new Response(null, { status: 101, webSocket: client }), socket }
  }

  webSocketMessage(socket, message) {
    const { ticket, isOpen } = socket.deserializeAttachment()
    if (!isOpen || (message.byteLength ?? message.length) > MAX_MESSAGE_BYTES) {
      drop(socket, "unexpected message")
      if (ticket) this.#end(ticket)
      return
    }
    const other = this.ctx.getWebSockets(ticket).find((each) => each !== socket)
    if (!other || !send(other, message)) this.#end(ticket)
  }

  webSocketClose(socket) {
    this.#leave(socket)
  }

  webSocketError(socket) {
    this.#leave(socket)
  }

  #leave(socket) {
    const { ticket } = socket.deserializeAttachment()
    drop(socket, "")
    if (ticket) this.#end(ticket)
  }

  #end(ticket) {
    for (const socket of this.ctx.getWebSockets(ticket)) drop(socket, "the other device left")
  }
}

/// Returns false when the connection is gone.
function send(socket, message) {
  try {
    socket.send(message)
    return true
  } catch {
    return false
  }
}

function drop(socket, reason) {
  try {
    socket.close(1000, reason)
  } catch {
    // It was already closed.
  }
}
