const $ = (selector, parent = document) => parent.querySelector(selector);
const form = (id) => $("#" + id);
const notice = $("#notice");
const dashboard = $("#dashboard");
const loginScreen = $("#login-screen");
const loginNotice = $("#login-notice");
const passwordResetScreen = $("#password-reset-screen");
const storefront = $("#storefront");
const customerScreen = $("#customer-dashboard");
const currency = new Intl.NumberFormat("vi-VN", { style: "currency", currency: "VND" });
const clock = new Intl.DateTimeFormat("vi-VN", { hour: "2-digit", minute: "2-digit", timeZone: "Asia/Ho_Chi_Minh" });
const vetPortraits = new Map([
  ["Vũ Mai", "/doctor-vu-mai.png"],
  ["Đỗ Minh", "/doctor-do-minh.png"],
  ["Hoàng Linh", "/doctor-hoang-linh.png"],
  ["Bùi Huy", "/doctor-bui-huy.png"]
]);
let session;
let loginRole = "CUSTOMER";
let registering = false;
let editingVetId;
let googleClientId = "";
let googleButtonRendered = false;
let pendingGoogleCredential = "";
let passwordResetToken = "";
let passwordResetRevision = 0;
let calendarVersion = 0;
let petVersion = 0;
let appointmentVersion = 0;
let invoiceVersion = 0;
let customerInvoiceVersion = 0;
let customerPet;
let customerVets = [];
let customerBranches = [];
let branchVetVersion = 0;
let customerQrUrls = new Map();
let customerOverviewVersion = 0;
let appointmentNames = { pets: new Map(), vets: new Map() };
let qrUrl;
let selectionVersion = 0;
let loadVersion = 0;
const billingPrices = new Map();
let deletingPrice = false;
let pendingPaymentQr;
let paymentQrVersion = 0;

function element(tag, text, className) {
  const result = document.createElement(tag);
  if (text !== undefined) result.textContent = text;
  if (className) result.className = className;
  return result;
}

function message(text, error = false) {
  const target = !passwordResetScreen.hidden ? $("#password-reset-notice")
    : loginScreen.open ? loginNotice
    : !customerScreen.hidden ? $("#customer-notice")
    : dashboard.hidden ? $("#store-notice") : notice;
  target.textContent = text;
  target.hidden = !text;
  target.dataset.error = String(error);
}

async function api(path, { method = "GET", body, binary = false } = {}) {
  const headers = {};
  if (body !== undefined) headers["Content-Type"] = body instanceof Blob ? body.type : "application/json";
  if (session && method !== "GET" && method !== "HEAD") headers["X-CSRF-Token"] = session.csrfToken;
  const response = await fetch("/api" + path, {
    method, headers, credentials: "same-origin", cache: "no-store",
    body: body instanceof Blob || body === undefined ? body : JSON.stringify(body)
  });
  if (!response.ok) {
    const data = await response.json().catch(() => ({}));
    if (response.status === 401 && session && path !== "/auth/login") {
      session = undefined;
      dashboard.hidden = true;
      customerScreen.hidden = true;
      location.reload();
    }
    throw Object.assign(new Error(data.message || "Yêu cầu thất bại."), { status: response.status, code: data.error });
  }
  return binary ? response.blob() : response.status === 204 ? null : response.json();
}

function value(target, name) {
  return target.elements.namedItem(name).value;
}

const clinicDate = new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Ho_Chi_Minh" });

function today(offset = 0) {
  return clinicDate.format(new Date(Date.now() + offset * 86_400_000));
}

const dateTime = new Intl.DateTimeFormat("vi-VN", {
  dateStyle: "medium", timeStyle: "short", timeZone: "Asia/Ho_Chi_Minh"
});

function filters(target) {
  return new URLSearchParams([...new FormData(target)].filter(([, entry]) => entry));
}

function options(select, values, label, placeholder = "Chọn…") {
  const previous = select.value;
  select.replaceChildren(new Option(placeholder, ""));
  for (const item of values) select.add(new Option(label(item), item.id));
  if (values.some((item) => String(item.id) === previous)) select.value = previous;
}

function action(text, handler, css = "secondary") {
  const button = element("button", text, css);
  button.type = "button";
  button.addEventListener("click", () => run(handler, button));
  return button;
}

function records(target, data, row, empty = "Chưa có dữ liệu.") {
  target.replaceChildren();
  if (!data.length) target.append(element("p", empty));
  for (const item of data) {
    const card = element("div", undefined, "record");
    card.append(...row(item));
    target.append(card);
  }
}

async function run(task, button) {
  if (button) button.disabled = true;
  message("");
  try {
    await task();
  } catch (error) {
    message(error.message || "Không kết nối được với phòng khám.", true);
  } finally {
    if (button && !["book-button", "customer-book-button"].includes(button.id)) button.disabled = false;
  }
}

function onSubmit(id, handler) {
  form(id).addEventListener("submit", (event) => {
    event.preventDefault();
    run(() => handler(event.currentTarget || form(id)), event.submitter);
  });
}

async function loadOwners(q = "", expandedId) {
  const [all, found, types] = await Promise.all([
    api("/owners"), q ? api("/owners?q=" + encodeURIComponent(q)) : null, api("/pets/types")
  ]);
  records($("#owner-list"), found ?? all, (owner) => [ownerDisclosure(owner)], "Không tìm thấy chủ nuôi.");
  if (expandedId !== undefined) {
    const disclosure = $("#owner-" + expandedId);
    if (disclosure) {
      disclosure.open = true;
    }
  }
  options(form("pet-add").elements.ownerId, all, (owner) => owner.name);
  options(form("pet-add").elements.typeId, types, (type) => type.name);
}

async function openPet(code) {
  if (location.hash !== "#pets") {
    history.replaceState(null, "", "#pets");
    await navigate();
  }
  await showPet(code);
}

function ownerDisclosure(owner) {
  const disclosure = detailDisclosure("owner-details", [
    element("strong", owner.name), element("span", owner.phone + " · " + owner.address)
  ], (target) => showOwner(owner.id, target));
  disclosure.id = "owner-" + owner.id;
  return disclosure;
}

function detailDisclosure(group, summaryContent, render) {
  const disclosure = element("details", undefined, "record-disclosure");
  disclosure.setAttribute("name", group);
  const summary = element("summary", undefined, "owner-summary");
  const label = element("span", "Xem chi tiết", "owner-toggle");
  summary.append(...summaryContent, label);
  const target = element("div", undefined, "owner-detail");
  disclosure.append(summary, target);
  disclosure.addEventListener("toggle", () => {
    label.textContent = disclosure.open ? "Ẩn chi tiết" : "Xem chi tiết";
    if (disclosure.open && !target.dataset.state) {
      target.dataset.state = "loading";
      target.textContent = "Đang tải thông tin…";
      Promise.resolve().then(() => {
        target.replaceChildren();
        return render(target);
      }).then(() => {
        target.dataset.state = "ready";
      }).catch((error) => {
        delete target.dataset.state;
        target.textContent = (error.message || "Không tải được thông tin.") + " Hãy đóng và mở lại để thử lại.";
      });
    }
  });
  return disclosure;
}

async function showOwner(id, target) {
  const [owner, pets] = await Promise.all([api("/owners/" + id), api("/pets?ownerId=" + id)]);
  const editor = document.createElement("form");
  editor.className = "card";
  const fields = [["name", "Họ và tên", 120], ["phone", "Số điện thoại", 32], ["address", "Địa chỉ", 240]];
  for (const [name, title, limit] of fields) {
    const label = element("label", title);
    const input = document.createElement("input");
    Object.assign(input, { name, value: owner[name], maxLength: limit, required: true });
    if (name === "phone") input.type = "tel";
    label.append(input);
    editor.append(label);
  }
  const save = element("button", "Lưu thay đổi");
  editor.append(save);
  editor.addEventListener("submit", (event) => {
    event.preventDefault();
    run(async () => {
      await api("/owners/" + id, { method: "PUT", body: Object.fromEntries(new FormData(editor)) });
      const disclosure = target.closest("details");
      await loadOwners(value(form("owner-search"), "q"), disclosure.open ? id : undefined);
      message("Đã cập nhật chủ nuôi.");
    }, save);
  });
  const list = element("div", undefined, "records");
  records(list, pets, (pet) => [element("strong", pet.name), element("span", pet.petCode),
    action("Xem hồ sơ", () => openPet(pet.petCode))], "Chủ nuôi chưa có thú cưng.");
  const remove = action("Xóa chủ nuôi", async () => {
    if (!window.confirm("Xóa hồ sơ chủ nuôi " + owner.name + "?")) return;
    await api("/owners/" + id, { method: "DELETE" });
    await loadOwners(value(form("owner-search"), "q"));
    message("Đã xóa chủ nuôi.");
  });
  remove.disabled = pets.length > 0;
  target.replaceChildren(element("h2", owner.name + " · #" + owner.id), editor,
    element("h3", "Thú cưng"), list, remove);
  if (pets.length) target.append(element("p", "Hồ sơ còn thú cưng nên chưa thể xóa."));
}

async function loadVets() {
  const vets = await api("/vets");
  const target = $("#vet-list");
  target.replaceChildren();
  if (!vets.length) {
    target.append(element("p", "Chưa có bác sĩ. Thêm bác sĩ để khách hàng có thể xem và đặt lịch.", "vet-empty-state"));
    return;
  }
  for (const vet of vets) target.append(vetCard(vet, "Sửa thông tin", () => openVetForm(vet)));
}

function vetCard(vet, actionText, handler) {
  const card = element("article", undefined, "vet-card");
  const portrait = element("div", undefined, "vet-card-portrait");
  const imagePath = vet.portrait || vetPortraits.get(vet.name);
  if (imagePath) {
    const image = element("img");
    image.src = imagePath;
    image.alt = "Bác sĩ " + vet.name;
    image.loading = "lazy";
    portrait.append(image);
  } else {
    portrait.setAttribute("aria-hidden", "true");
    portrait.append(element("span", vet.name.trim().charAt(0).toUpperCase() || "B", "vet-card-initial"));
  }
  const details = element("div", undefined, "vet-card-details");
  details.append(element("span", "BÁC SĨ THÚ Y", "vet-card-eyebrow"), element("h2", vet.name));
  const specialties = element("div", undefined, "vet-card-specialties");
  for (const specialty of vet.specialties) specialties.append(element("span", specialty));
  details.append(specialties);
  const actions = element("div", undefined, "vet-card-actions");
  actions.append(action(actionText, handler, "vet-card-action"));
  const figure = element("figure", undefined, "vet-card-figure");
  figure.append(portrait);
  if (vet.caption) figure.append(element("figcaption", vet.caption, "vet-portrait-caption"));
  card.append(figure, details, actions);
  return card;
}

function openVetForm(vet) {
  const target = form("vet-form");
  target.reset();
  editingVetId = vet?.id;
  if (vet) {
    target.elements.name.value = vet.name;
    target.elements.specialties.value = vet.specialties.join(", ");
    target.elements.caption.value = vet.caption ?? "";
  }
  $("#vet-remove-portrait-label").hidden = !vet?.portrait;
  target.elements.specialties.setCustomValidity("");
  $("#vet-form-title").textContent = vet ? "Cập nhật bác sĩ" : "Thêm bác sĩ";
  $("#vet-submit").textContent = vet ? "Lưu thay đổi" : "Lưu bác sĩ";
  target.hidden = false;
  target.elements.name.focus();
}

function closeVetForm() {
  const target = form("vet-form");
  target.reset();
  target.elements.specialties.setCustomValidity("");
  target.hidden = true;
  editingVetId = undefined;
}

async function saveVet(target) {
  const specialties = value(target, "specialties").split(",").map((item) => item.trim()).filter(Boolean);
  if (!specialties.length) {
    target.elements.specialties.setCustomValidity("Nhập ít nhất một chuyên khoa.");
    target.elements.specialties.reportValidity();
    return;
  }
  target.elements.specialties.setCustomValidity("");
  const id = editingVetId;
  const file = target.elements.portrait.files[0];
  let portrait = target.elements.removePortrait.checked ? "" : undefined;
  if (file) {
    if (file.size > 512 * 1024 || !["image/jpeg", "image/png"].includes(file.type))
      throw new Error("Chọn ảnh PNG hoặc JPEG tối đa 512 KB.");
    portrait = await new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onload = () => resolve(reader.result);
      reader.onerror = () => reject(new Error("Không đọc được ảnh bác sĩ."));
      reader.readAsDataURL(file);
    });
  }
  await api(id === undefined ? "/vets" : "/vets/" + id, {
    method: id === undefined ? "POST" : "PUT",
    body: { name: value(target, "name").trim(), specialties, portrait, caption: value(target, "caption").trim() }
  });
  closeVetForm();
  await loadVets();
  message(id === undefined ? "Đã thêm bác sĩ." : "Đã cập nhật bác sĩ.");
}

function branchLabel(branch) {
  return branch.address ? branch.name + " · " + branch.address : branch.name;
}

async function loadCustomerBranches() {
  customerBranches = await api("/customer/branches");
  const placeholder = customerBranches.length ? "Chọn cơ sở" : "Chưa có cơ sở nhận lịch";
  options(form("customer-booking").elements.branchId, customerBranches, branchLabel, placeholder);
  options($("#customer-vet-branch"), customerBranches, branchLabel, placeholder);
  options($("#customer-price-branch"), customerBranches, branchLabel, placeholder);
}

async function loadCustomerPrices() {
  const branchId = $("#customer-price-branch").value;
  const target = $("#customer-price-list");
  target.textContent = branchId ? "Đang tải bảng giá…" : "Chọn cơ sở để xem bảng giá.";
  if (!branchId) return;
  const prices = await api("/customer/branches/" + encodeURIComponent(branchId) + "/prices");
  if ($("#customer-price-branch").value === branchId)
    records(target, prices, (price) => [element("strong", price.name),
      element("span", currency.format(price.unitPrice), "amount")], "Cơ sở chưa có dịch vụ.");
}

async function loadCustomerVetDirectory() {
  await loadCustomerBranches();
  await showBranchVetDirectory();
}

async function showBranchVetDirectory() {
  const select = $("#customer-vet-branch");
  const branchId = select.value;
  const target = $("#customer-vet-list");
  target.replaceChildren();
  if (!branchId) {
    target.append(element("p", customerBranches.length ? "Chọn cơ sở để xem bác sĩ." : "Chưa có cơ sở nhận lịch."));
    return;
  }
  const vets = await api("/customer/vets?" + new URLSearchParams({ branchId }));
  if (select.value !== branchId) return;
  if (!vets.length) target.append(element("p", "Cơ sở này chưa có thông tin bác sĩ.", "vet-empty-state"));
  for (const vet of vets) target.append(vetCard(vet, "Đặt lịch", () => bookWithVet(vet, branchId)));
}

async function bookWithVet(vet, branchId) {
  if (!customerPet) {
    message("Chọn thú cưng trước khi đặt lịch với bác sĩ.");
    setCustomerView("customer-overview-view");
    $("#customer-pets-panel").scrollIntoView({ behavior: "smooth", block: "start" });
    return;
  }
  const booking = form("customer-booking");
  booking.elements.branchId.value = branchId;
  booking.elements.specialty.value = "";
  await loadBookingVets();
  if (booking.elements.branchId.value !== branchId) return;
  booking.elements.vetId.value = String(vet.id);
  setCustomerView("customer-appointments");
  $("#customer-appointments").scrollIntoView({ behavior: "smooth", block: "start" });
  booking.elements.specialty.focus({ preventScroll: true });
}

async function showPet(code, inline) {
  const current = inline ? null : ++petVersion;
  const data = await api("/pet-details/" + encodeURIComponent(code.trim().toUpperCase()));
  if (!inline && current !== petVersion) return;
  const detail = inline ?? $("#pet-detail-content");
  const publicLink = element("a", "Mở hồ sơ công khai ↗");
  publicLink.href = (await api("/pets/" + encodeURIComponent(data.pet.petCode) + "/qr-link")).path;
  if (!inline && current !== petVersion) return;
  publicLink.target = "_blank";
  publicLink.rel = "noopener";
  const qr = element("div", undefined, "qr-preview");
  detail.replaceChildren(
    element("h2", data.pet.name + " · " + data.pet.petCode),
    element("h3", "Hồ sơ và chủ nuôi · AWS"),
    element("p", "Ngày sinh " + data.pet.birthDate + " · Hồ sơ #" + data.pet.id),
    element("p", data.owner.name + " · " + data.owner.phone + " · " + data.owner.address),
    publicLink, qr,
    element("h3", "Lịch sử khám · GCP")
  );
  if (!data.visitsAvailable) detail.append(element("p", "GCP đang gián đoạn. Bạn vẫn xem được hồ sơ và chủ nuôi trên AWS.", "warning"));
  else if (data.visits.length) {
    const list = element("ul");
    for (const visit of data.visits) list.append(element("li", visit.visitDate + " · " + visit.description));
    detail.append(list);
  } else detail.append(element("p", "Chưa có lượt khám."));
  detail.append(action("Ghi lượt khám mới", async () => {
    history.replaceState(null, "", "#visits");
    await navigate();
    form("visit-add").elements.petId.value = data.pet.id;
  }));
  if (!inline) {
    $("#pet-detail").hidden = false;
    $("#pet-detail").open = true;
    $("#pet-detail").scrollIntoView({ block: "nearest" });
  }
  try {
    const blob = await api("/pets/" + data.pet.petCode + "/qr", { binary: true });
    if (inline ? !inline.isConnected : current !== petVersion) return;
    const url = URL.createObjectURL(blob);
    const image = element("img");
    image.alt = "Mã QR hồ sơ " + data.pet.petCode;
    image.addEventListener("load", () => URL.revokeObjectURL(url), { once: true });
    image.addEventListener("error", () => URL.revokeObjectURL(url), { once: true });
    image.src = url;
    qr.append(image);
  } catch {
    if (inline || current === petVersion) qr.append(element("p", "Chưa tải được mã QR.", "warning"));
  }
}

async function loadPets() {
  records($("#pet-list"), await api("/pets"), (pet) => [
    detailDisclosure("pet-details", [element("strong", pet.name + " · " + pet.petCode)],
      (target) => showPet(pet.petCode, target))
  ]);
}

function invalidateSlots() {
  selectionVersion += 1;
  $("#slot-field").hidden = true;
  $("#slots").replaceChildren();
  $("#book-button").disabled = true;
}

async function appointmentHistory() {
  const current = ++appointmentVersion;
  const target = $("#appointment-list");
  const notice = $("#appointment-day-status");
  const filter = form("appointment-filter");
  if (!filter.elements.date.value) filter.elements.date.value = today();
  const query = filters(filter);
  const date = query.get("date").split("-").reverse().join("/");
  notice.textContent = "Đang tải lịch ngày " + date + "…";
  target.replaceChildren();
  $("#appointment-timeline").replaceChildren();
  let history;
  try {
    history = await api("/appointments?" + query);
  } catch (error) {
    if (current === appointmentVersion) notice.textContent = "Không tải được lịch ngày " + date + ". " + error.message;
    return;
  }
  if (current !== appointmentVersion) return;
  notice.textContent = history.length
    ? date + " · " + history.length + " lịch hẹn"
    : "Không có lịch hẹn phù hợp ngày " + date + ".";
  renderAppointmentTimeline(history);
  target.replaceChildren();
  for (const [status, label] of Object.entries(statuses)) {
    if (query.has("status") && query.get("status") !== status) continue;
    const group = element("section", undefined, "appointment-group");
    group.id = "appointment-group-" + status;
    const list = element("div", undefined, "records appointment-record");
    group.append(element("h3", label), list);
    records(list, history.filter((entry) => entry.status === status), (booking) => {
    const entry = [element("strong", dateTime.format(new Date(booking.startTime))),
      element("span", (appointmentNames.pets.get(booking.petId) ?? "Thú cưng #" + booking.petId) + " · "
        + (appointmentNames.vets.get(booking.vetId) ?? "Bác sĩ #" + booking.vetId)),
      element("span", statuses[booking.status], "state")];
    const actions = element("div", undefined, "appointment-footer");
    const update = (status, label, result) => action(label, async () => {
      if (status === "CANCELLED" && !window.confirm("Hủy lịch hẹn này?")) return;
      const updated = await api("/appointments/" + booking.id, { method: "PATCH", body: { status } });
      if (status === "COMPLETED" && updated.visitId) {
        window.history.replaceState(null, "", "#billing");
        await navigate();
        const invoice = form("invoice");
        invoice.elements.petId.value = String(booking.petId);
        await visitOptions();
        invoice.elements.visitId.value = String(updated.visitId);
        await loadInvoiceVisitNotes();
        invoice.scrollIntoView({ block: "nearest" });
        message("Đã lưu lượt khám. Bạn có thể chỉnh nội dung và lập hóa đơn.");
        return;
      }
      invalidateSlots();
      const fields = filter.elements;
      fields.date.value = clinicDate.format(new Date(updated.startTime));
      if (fields.status.value && fields.status.value !== updated.status) fields.status.value = updated.status;
      if (fields.vetId.value && Number(fields.vetId.value) !== updated.vetId) fields.vetId.value = String(updated.vetId);
      await appointmentHistory();
      $("#appointment-" + updated.id)?.scrollIntoView({ block: "nearest" });
      message(result);
    });
    if (booking.status === "BOOKED") actions.append(update("CONFIRMED", "Xác nhận", "Đã xác nhận lịch hẹn."));
    if (booking.status === "CONFIRMED") actions.append(update("COMPLETED", "Đã khám", "Đã cập nhật lịch hẹn."));
    if (booking.status === "BOOKED" || booking.status === "CONFIRMED") {
      const cancel = update("CANCELLED", "Hủy lịch", "Đã hủy lịch hẹn.");
      cancel.classList.add("cancel-appointment");
      actions.append(cancel);
    }
    const heading = element("div", undefined, "appointment-heading");
    heading.id = "appointment-" + booking.id;
    heading.append(...entry);
    const row = [heading];
    if (booking.details) row.push(detailDisclosure("shop-appointments", [], (target) => target.append(bookingDetails(booking.details))));
    row.push(actions);
    return row;
    }, "Không có lịch hẹn.");
    target.append(group);
  }
}

function renderAppointmentTimeline(history) {
  const target = $("#appointment-timeline");
  const time = new Intl.DateTimeFormat("vi-VN", { hour: "2-digit", minute: "2-digit", timeZone: "Asia/Ho_Chi_Minh" });
  target.replaceChildren();
  for (let minute = 480; minute < 1020; minute += 30) {
    const clock = String(Math.floor(minute / 60)).padStart(2, "0") + ":" + String(minute % 60).padStart(2, "0");
    const entries = history.filter((item) => time.format(new Date(item.startTime)) === clock);
    const tile = element(entries.length ? "a" : "span", clock);
    if (entries.length) {
      tile.href = "#appointment-group-" + entries[0].status;
      tile.addEventListener("click", (event) => {
        event.preventDefault();
        $(tile.getAttribute("href")).scrollIntoView({ behavior: "smooth" });
      });
      for (const [status, label] of Object.entries(statuses)) {
        const count = entries.filter((item) => item.status === status).length;
        if (count) tile.append(element("small", count + " " + label.toLowerCase()));
      }
    }
    target.append(tile);
  }
}

async function loadBooking() {
  const booking = form("booking");
  const [pets, vets] = await Promise.all([api("/pets"), api("/vets")]);
  options(booking.elements.petId, pets, (pet) => pet.name + " · " + pet.petCode);
  options(booking.elements.vetId, vets, (vet) => vet.name);
  options(form("appointment-filter").elements.vetId, vets, (vet) => vet.name, "Tất cả");
  appointmentNames = { pets: new Map(pets.map((pet) => [pet.id, pet.name])), vets: new Map(vets.map((vet) => [vet.id, vet.name])) };
  if (!booking.elements.date.value) booking.elements.date.value = today();
  invalidateSlots();
  await appointmentHistory();
}

async function slots() {
  const booking = form("booking");
  if (!booking.reportValidity()) return;
  const query = new URLSearchParams({ petId: value(booking, "petId"), vetId: value(booking, "vetId"), date: value(booking, "date") });
  const pending = ++selectionVersion;
  const values = await api("/appointments/available?" + query);
  if (pending !== selectionVersion) return;
  renderSlots(values, $("#slots"), $("#slot-field"), $("#book-button"));
}

function renderSlots(values, target, field, button) {
  target.replaceChildren();
  button.disabled = true;
  for (const item of values) {
    const label = element("label", undefined, "slot");
    const input = element("input");
    input.type = "radio";
    input.name = "startTime";
    input.value = item.startTime;
    input.disabled = !item.available;
    input.addEventListener("change", () => { button.disabled = false; });
    label.title = item.available ? "Còn trống" : "Đã có lịch";
    label.append(input, element("span", clock.format(new Date(item.startTime))));
    target.append(label);
  }
  field.hidden = false;
}

async function visitOptions() {
  const invoice = form("invoice");
  const pet = value(invoice, "petId");
  const selected = invoice.elements.visitId.value;
  $("#invoice-visit-notes").hidden = true;
  options(invoice.elements.visitId, [], () => "");
  if (!pet) return;
  const visits = await api("/visits?petId=" + pet);
  if (pet !== value(invoice, "petId")) return;
  options(invoice.elements.visitId, visits, invoiceVisitLabel);
  if (visits.some((visit) => String(visit.id) === selected)) invoice.elements.visitId.value = selected;
  await loadInvoiceVisitNotes();
}

function invoiceVisitLabel(visit) {
  return "#" + visit.id + " · " + visit.visitDate + " · " + visit.description;
}

async function loadInvoiceVisitNotes() {
  const invoice = form("invoice");
  const id = invoice.elements.visitId.value;
  const notes = $("#invoice-visit-notes");
  notes.hidden = true;
  if (!id) return;
  const visit = await api("/visits/" + id);
  if (id !== invoice.elements.visitId.value) return;
  invoice.elements.visitNotes.value = visit.description;
  notes.hidden = false;
}

async function saveVisitNotes(id, field) {
  const description = field.value.trim();
  if (!description) throw new Error("Nhập nội dung lượt khám.");
  const visit = await api("/visits/" + id, { method: "PATCH", body: { description } });
  const option = Array.from(form("invoice").elements.visitId.options).find((item) => item.value === String(visit.id));
  if (option) option.textContent = invoiceVisitLabel(visit);
  message("Đã lưu nội dung lượt khám.");
}

function showTotal() {
  const total = Array.from($("#prices").querySelectorAll("input")).reduce(
    (sum, input) => sum + (Number(input.value) || 0) * Number(input.dataset.unitPrice), 0);
  $("#invoice-total").textContent = "Tổng dự kiến " + currency.format(total);
}

async function loadBilling() {
  const [pets, prices] = await Promise.all([api("/pets"), api("/prices")]);
  options(form("invoice").elements.petId, pets, (pet) => pet.name + " · " + pet.petCode);
  options(form("invoice-filter").elements.petId, pets, (pet) => pet.name + " · " + pet.petCode, "Tất cả");
  billingPrices.clear();
  for (const price of prices) billingPrices.set(price.id, price);
  for (const input of $("#prices").querySelectorAll("input[data-price-id]")) {
    if (!billingPrices.has(Number(input.dataset.priceId))) input.closest("tr").remove();
  }
  renderPrices();
  $("#payment-qr-form").hidden = false;
  $("#payment-qr-edit").hidden = false;
  await Promise.all([visitOptions(), loadInvoices()]);
  if ($("#payment-qr-settings").open) await loadPaymentQr();
}

function priceInput(target) {
  return { name: value(target, "name").trim(), unitPrice: Number(value(target, "unitPrice")) };
}

function renderPrices() {
  const select = $("#invoice-service");
  const selected = new Set([...$("#prices").querySelectorAll("input")].map((input) => Number(input.dataset.priceId)));
  const search = $("#invoice-service-search").value.trim().toLocaleLowerCase("vi");
  options(select, [...billingPrices.values()].filter((price) => !selected.has(price.id)
    && price.name.toLocaleLowerCase("vi").includes(search)),
    (price) => price.name + " · " + currency.format(price.unitPrice));
  $("#invoice-service-add").disabled = deletingPrice || !select.value || selected.size >= 100;
  $("#invoice-service-delete").disabled = deletingPrice || !select.value;
  $("#invoice-service-edit").disabled = deletingPrice || !select.value;
  showTotal();
}

$("#invoice-service").addEventListener("change", renderPrices);
$("#invoice-service-search").addEventListener("input", renderPrices);
$("#invoice-service-edit").addEventListener("click", () => {
  const price = billingPrices.get(Number($("#invoice-service").value));
  if (!price) return;
  const editor = form("service-edit");
  editor.dataset.priceId = price.id;
  editor.elements.name.value = price.name;
  editor.elements.unitPrice.value = price.unitPrice;
  $("#service-edit-error").hidden = true;
  $("#service-edit-dialog").showModal();
});
$("#service-edit-cancel").addEventListener("click", () => $("#service-edit-dialog").close());
onSubmit("service-edit", async (editor) => {
  const errorNotice = $("#service-edit-error");
  errorNotice.hidden = true;
  try {
    const price = await api("/prices/" + editor.dataset.priceId, { method: "PUT", body: priceInput(editor) });
    billingPrices.set(price.id, price);
    $("#invoice-service-search").value = "";
    renderPrices();
    $("#invoice-service").value = String(price.id);
    renderPrices();
    $("#service-edit-dialog").close();
    message("Đã cập nhật dịch vụ.");
  } catch (error) {
    errorNotice.textContent = error.message;
    errorNotice.hidden = false;
  }
});
$("#payment-qr-settings").addEventListener("toggle", () => {
  if ($("#payment-qr-settings").open) run(loadPaymentQr);
});
$("#invoice-service-delete").addEventListener("click", () => run(async () => {
  const price = billingPrices.get(Number($("#invoice-service").value));
  if (!price || deletingPrice || !window.confirm("Xóa “" + price.name + "” khỏi bảng giá? Hóa đơn đã lập vẫn giữ dịch vụ này.")) return;
  deletingPrice = true;
  renderPrices();
  try {
    await api("/prices/" + price.id, { method: "DELETE" });
    billingPrices.delete(price.id);
    message("Đã xóa dịch vụ khỏi bảng giá.");
  } finally {
    deletingPrice = false;
    renderPrices();
    $("#invoice-service").focus();
  }
}));
$("#invoice-service-add").addEventListener("click", () => {
  const price = billingPrices.get(Number($("#invoice-service").value));
  if (!price) return;
  const row = element("tr");
  const service = element("td");
  const label = element("label", undefined, "price-row");
  const input = element("input");
  input.type = "number";
  input.min = "1";
  input.max = "1000";
  input.required = true;
  input.value = "1";
  input.dataset.priceId = price.id;
  input.dataset.unitPrice = price.unitPrice;
  input.addEventListener("input", showTotal);
  input.setAttribute("aria-label", "Số lượng " + price.name);
  label.append(element("span", price.name), input);
  service.append(label);
  const controls = element("td");
  const remove = action("Xóa", () => {
    row.remove();
    renderPrices();
    $("#invoice-service").focus();
  });
  remove.setAttribute("aria-label", "Xóa " + price.name + " khỏi hóa đơn");
  controls.append(remove);
  row.append(service, element("td", currency.format(price.unitPrice), "amount"), controls);
  $("#prices").append(row);
  renderPrices();
  input.focus();
});

function showQrPreview(img, blob) {
  img.parentElement.hidden = !blob;
  if (!blob) {
    img.removeAttribute("src");
    return;
  }
  const url = URL.createObjectURL(blob);
  const release = () => URL.revokeObjectURL(url);
  img.addEventListener("load", release, { once: true });
  img.addEventListener("error", release, { once: true });
  img.src = url;
}

async function loadPaymentQr() {
  const version = ++paymentQrVersion;
  const status = $("#payment-qr-status");
  try {
    const blob = await api("/shop/payment-qr", { binary: true });
    if (version !== paymentQrVersion) return;
    showQrPreview($("#payment-qr-current"), blob);
    status.textContent = "Mã QR đang dùng trên hóa đơn chưa thanh toán.";
  } catch (error) {
    if (version !== paymentQrVersion) return;
    showQrPreview($("#payment-qr-current"));
    status.textContent = error.status === 404 ? "Phòng khám chưa có mã QR thanh toán." : "Chưa tải được mã QR đang dùng.";
  }
}

function selectPaymentQr(file) {
  const valid = file && ["image/png", "image/jpeg"].includes(file.type) && file.size <= 512 * 1024;
  pendingPaymentQr = valid ? file : undefined;
  showQrPreview($("#payment-qr-pending"), pendingPaymentQr);
  $("#save-payment-qr").disabled = !pendingPaymentQr;
  if (file && !valid) throw new Error("Chọn ảnh QR PNG hoặc JPEG tối đa 512 KB.");
}

async function loadInvoices() {
  const current = ++invoiceVersion;
  const filter = form("invoice-filter");
  if (!filter.elements.date.value) filter.elements.date.value = today();
  const items = await api("/invoices?" + filters(filter));
  const branch = items.some((invoice) => !invoice.branchName) ? await api("/shop/branch").catch(() => null) : null;
  if (current !== invoiceVersion) return;
  records($("#invoice-list"), items, (invoice) => [invoiceDisclosure(invoice, undefined, branch)], "Không có hóa đơn phù hợp.");
}

function paymentState(invoice) {
  const status = element("span", invoice.paid ? "Đã thanh toán" : "Chưa thanh toán", "state payment-state");
  status.dataset.state = invoice.paid ? "up" : "down";
  return status;
}

function invoiceBranchLabel(invoice, branch) {
  return invoice.branchName ? branchLabel({ name: invoice.branchName, address: invoice.branchAddress })
    : branch ? branchLabel(branch) : "Phòng khám chính";
}

function invoiceSummary(invoice, branch) {
  const name = element("div", undefined, "invoice-summary-name");
  name.append(element("strong", "#" + invoice.id + " · " + invoice.petName),
    element("span", invoiceBranchLabel(invoice, branch), "invoice-summary-branch"));
  return [name,
    element("span", dateTime.format(new Date(invoice.createdAt))), element("span", currency.format(invoice.total), "amount"),
    paymentState(invoice)];
}

function invoiceLines(items) {
  const wrapper = element("div", undefined, "table-scroll");
  const table = element("table", undefined, "invoice-lines");
  const headings = table.createTHead().insertRow();
  for (const title of ["Dịch vụ", "Số lượng", "Đơn giá", "Thành tiền"]) {
    const cell = element("th", title);
    cell.scope = "col";
    headings.append(cell);
  }
  const body = table.createTBody();
  for (const item of items) {
    const row = body.insertRow();
    for (const data of [item.name, item.quantity, currency.format(item.unitPrice), currency.format(item.lineTotal)]) {
      row.insertCell().textContent = data;
    }
  }
  wrapper.append(table);
  return wrapper;
}

function invoiceDisclosure(invoice, customerPath, branch) {
  const query = customerPath && branch ? "?" + new URLSearchParams({ branchId: branch.id }) : "";
  const path = (customerPath ?? "") + "/invoices/" + invoice.id;
  const disclosure = detailDisclosure(customerPath ? "customer-invoices" : "shop-invoices", invoiceSummary(invoice, branch),
    async (target) => {
      const current = await api(path + query);
      $(".payment-state", disclosure).replaceWith(paymentState(current));
      await showInvoice(current, target, customerPath, branch);
    });
  $("summary", disclosure).classList.add("invoice-summary");
  disclosure.dataset.invoiceId = invoice.id;
  disclosure.dataset.invoicePath = path + query;
  return disclosure;
}

async function showInvoice(invoice, target = $("#invoice-result-content"), customerPath, branch) {
  const path = "/invoices/" + invoice.id;
  const layout = element("div", undefined, "invoice-layout");
  const content = element("div", undefined, "invoice-content");
  const payment = element("aside", undefined, "invoice-payment");
  payment.hidden = true;
  content.append(
    element("h2", "Hóa đơn #" + invoice.id),
    element("p", invoice.ownerName + " · " + invoice.petName),
    element("p", "Ngày lập " + dateTime.format(new Date(invoice.createdAt)) + " · Lượt khám #" + invoice.visitId),
    element("p", "Cơ sở khám: " + invoiceBranchLabel(invoice, branch ?? (!customerPath && !invoice.branchName
      ? await api("/shop/branch").catch(() => null) : null))),
    invoiceLines(invoice.items),
    element("p", "Tổng tiền " + currency.format(invoice.total)),
    paymentState(invoice)
  );
  layout.append(content, payment);
  target.replaceChildren(layout);
  if (target.id === "invoice-result-content") {
    $("#invoice-result").dataset.invoiceId = invoice.id;
    $("#invoice-result").hidden = false;
    $("#invoice-result").open = true;
    $("#invoice-result").scrollIntoView({ block: "nearest" });
  }
  if (customerPath) {
    if (!invoice.paid) {
      const query = branch ? "?" + new URLSearchParams({ branchId: branch.id }) : "";
      const pay = invoiceQrToggle(payment, customerPath + path + "/payment-qr" + query, invoice.id, "Thanh toán");
      const actions = element("div", undefined, "invoice-actions");
      actions.append(pay);
      content.append(actions);
    }
    return;
  }
  const notes = element("details");
  notes.append(element("summary", "Nội dung lượt khám"));
  notes.addEventListener("toggle", () => {
    if (!notes.open || notes.dataset.loaded) return;
    run(async () => {
      const visit = await api("/visits/" + invoice.visitId);
      const field = element("textarea");
      field.value = visit.description;
      field.maxLength = 1000;
      field.rows = 3;
      field.setAttribute("aria-label", "Nội dung lượt khám");
      notes.append(field, action("Lưu nội dung lượt khám", () => saveVisitNotes(invoice.visitId, field)));
      notes.dataset.loaded = "true";
    });
  });
  content.append(notes);
  const actions = element("div", undefined, "invoice-actions");
  actions.append(
    action(invoice.paid ? "Đánh dấu chưa thanh toán" : "Xác nhận đã thanh toán", async () => {
      if (!window.confirm(invoice.paid ? "Chuyển hóa đơn về chưa thanh toán?" : "Xác nhận shop đã nhận đủ tiền?")) return;
      const updated = await api(path + "/payment", { method: "PATCH", body: { paid: !invoice.paid } });
      for (const row of document.querySelectorAll('[data-invoice-id="' + invoice.id + '"]')) {
        const state = row.querySelector(".payment-state");
        if (state) state.replaceWith(paymentState(updated));
        const panel = row.querySelector(".owner-detail");
        if (panel && panel !== target) {
          row.open = false;
          delete panel.dataset.state;
        }
      }
      const result = $("#invoice-result");
      if (result.dataset.invoiceId === String(invoice.id) && target.id !== "invoice-result-content") {
        result.hidden = true;
        result.open = false;
      }
      await showInvoice(updated, target);
      message("Đã cập nhật trạng thái thanh toán.");
    }),
    action("Tải PDF", async () => {
      const blob = await api(path + "/pdf", { binary: true });
      const url = URL.createObjectURL(blob);
      const link = element("a");
      link.href = url;
      link.download = "hoa-don-" + invoice.id + ".pdf";
      link.click();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    })
  );
  if (!invoice.paid) actions.append(invoiceQrToggle(payment, "/shop/payment-qr", invoice.id, "Hiện mã QR"));
  content.append(actions);
}

function invoiceQrToggle(payment, path, id, label) {
  const toggle = action(label, async () => {
    if (payment.hidden) {
      await renderInvoiceQr(payment, path, id);
      toggle.textContent = "Ẩn mã QR";
    } else {
      payment.hidden = true;
      toggle.textContent = label;
    }
    toggle.setAttribute("aria-expanded", String(!payment.hidden));
  });
  toggle.setAttribute("aria-expanded", "false");
  return toggle;
}

async function renderInvoiceQr(payment, path, invoiceId) {
  payment.hidden = false;
  payment.replaceChildren(element("h3", "Quét mã chuyển khoản"), element("p", "Đang tải mã QR…"));
  try {
    const blob = await api(path, { binary: true });
    if (!payment.isConnected) return;
    const img = element("img");
    img.alt = "Mã QR chuyển khoản của phòng khám";
    const qr = element("div", undefined, "qr-preview");
    qr.append(img);
    payment.replaceChildren(element("h3", "Quét mã chuyển khoản"), qr,
      element("p", "Nội dung chuyển khoản PETCLINIC " + invoiceId),
      element("p", "Phòng khám sẽ xác nhận sau khi nhận tiền."));
    showQrPreview(img, blob);
  } catch (error) {
    if (payment.isConnected) payment.replaceChildren(element("p",
      error.status === 404 ? "Mã QR hiện không khả dụng. Vui lòng kiểm tra lại trạng thái hóa đơn."
        : "Chưa tải được mã QR thanh toán.", "warning"));
  }
}

const statuses = { BOOKED: "Chờ xác nhận", CONFIRMED: "Đã xác nhận", CANCELLED: "Đã hủy", COMPLETED: "Đã khám" };

async function loadOverview() {
  const metrics = [
    ["appointments", "/appointments?date=" + today(), (items) => items.filter((item) => item.status !== "CANCELLED").length],
    ["pets", "/pets", (items) => items.length],
    ["invoices", "/invoices", (items) => items.length]
  ];
  await Promise.all([
    ...metrics.map(async ([name, path, count]) => {
      const target = $("#metric-" + name);
      target.textContent = "…";
      try { target.textContent = count(await api(path)); }
      catch { target.textContent = "—"; }
    }),
    ...["aws", "gcp"].map(async (cloud) => {
      const target = $("#health-" + cloud);
      target.textContent = "Đang kiểm tra";
      delete target.dataset.state;
      let healthy = false;
      try { healthy = (await api("/system/health/" + cloud)).status === "UP"; }
      catch { /* Dịch vụ hoặc đường kết nối hiện không phản hồi. */ }
      target.dataset.state = healthy ? "up" : "down";
      target.textContent = healthy ? "Hoạt động" : "Gián đoạn";
    })
  ]);
}

async function loadCustomerPetTypes() {
  const target = form("customer-pet-add");
  target.elements.birthDate.max = today();
  const types = await api("/customer/pet-types");
  options(target.elements.typeId, types, (type) => type.name);
  $("#customer-save-pet").disabled = types.length === 0;
}

async function loadCustomerPets(preferredCode) {
  const pets = await api("/customer/pets");
  options($("#customer-invoice-pet"), pets.map((pet) => ({ ...pet, id: pet.petCode })),
    (pet) => pet.name + " · " + pet.petCode, "Tất cả thú cưng");
  if (!$("#customer-invoices").hidden) await loadCustomerInvoices();
  for (const url of customerQrUrls.values()) URL.revokeObjectURL(url);
  customerQrUrls.clear();
  const target = $("#customer-pets");
  target.replaceChildren();
  if (!pets.length) {
    const empty = element("div", undefined, "customer-empty-state");
    empty.append(element("span", "🐾"), element("strong", "Bắt đầu hồ sơ của bé"),
      element("p", "Thêm thú cưng để đặt lịch khám và theo dõi chăm sóc."));
    target.append(empty);
  }
  for (const pet of pets) {
    const card = element("article", undefined, "customer-pet-card");
    const info = element("div", undefined, "customer-pet-info");
    info.append(element("span", "HỒ SƠ THÚ CƯNG", "customer-pet-eyebrow"),
      element("h3", pet.name), element("p", pet.petCode + " · Ngày sinh " + pet.birthDate));
    const actions = element("div", undefined, "customer-pet-actions");
    actions.append(action(customerPet?.petCode === pet.petCode ? "Đang xem lịch" : "Đặt lịch và xem hồ sơ",
      () => toggleCustomerPet(pet), "customer-pet-booking"));
    const publicLink = element("a", "Hồ sơ công khai ↗");
    publicLink.href = "/pet/" + encodeURIComponent(pet.petCode);
    publicLink.target = "_blank";
    publicLink.rel = "noopener noreferrer";
    actions.append(publicLink);
    info.append(actions);

    const qrFigure = element("figure", undefined, "customer-pet-qr");
    const image = element("img");
    image.alt = "Mã QR hồ sơ " + pet.name + " (" + pet.petCode + ")";
    image.loading = "lazy";
    image.width = 120;
    image.height = 120;
    qrFigure.append(image, element("figcaption", "Quét để mở hồ sơ"));
    card.append(info, qrFigure);
    target.append(card);
    loadCustomerPetQr(pet, card, image);
  }
  $("#customer-add-pet").open = pets.length === 0;
  $("#customer-pet-count").textContent = String(pets.length);
  $("#customer-pet-count-panel").textContent = String(pets.length);
  const selected = pets.find((pet) => pet.petCode === preferredCode) ?? pets[0];
  if (selected) await showCustomerPet(selected);
  else {
    customerPet = undefined;
    setCustomerView("customer-overview-view");
  }
  await loadCustomerReminders(pets);
}

async function loadCustomerPetQr(pet, card, image) {
  try {
    const blob = await api("/customer/pets/" + encodeURIComponent(pet.petCode) + "/qr", { binary: true });
    if (!card.isConnected) return;
    const url = URL.createObjectURL(blob);
    customerQrUrls.set(pet.petCode, url);
    image.addEventListener("load", () => {
      if (customerQrUrls.get(pet.petCode) === url) {
        URL.revokeObjectURL(url);
        customerQrUrls.delete(pet.petCode);
      }
    }, { once: true });
    image.src = url;
  } catch (error) {
    if (card.isConnected) {
      const unavailable = element("span", "QR chưa tải", "customer-qr-error");
      unavailable.title = error.message;
      image.replaceWith(unavailable);
    }
  }
}

async function loadCustomerReminders(pets) {
  const version = ++customerOverviewVersion;
  const list = $("#customer-reminder-list");
  const todayCount = $("#customer-reminder-today");
  const overdueCount = $("#customer-reminder-overdue");
  const nextCount = $("#customer-reminder-next");
  const overallCount = $("#customer-reminder-count");
  const empty = element("div", undefined, "customer-empty-state");
  if (!pets.length) {
    empty.append(element("span", "🐾"), element("strong", "Chưa có lịch nhắc"),
      element("p", "Thêm thú cưng rồi đặt lịch để theo dõi chăm sóc tại đây."));
    list.replaceChildren(empty);
    todayCount.textContent = "0";
    overdueCount.textContent = "0";
    nextCount.textContent = "0";
    overallCount.textContent = "0";
    return;
  }
  list.replaceChildren(element("p", "Đang tải lịch hẹn…", "customer-reminder-loading"));
  const results = await Promise.all(pets.map(async (pet) => {
    try {
      const appointments = await api("/customer/pets/" + encodeURIComponent(pet.petCode) + "/appointments");
      return appointments.map((appointment) => ({ appointment, pet }));
    } catch (error) {
      return { pet, error };
    }
  }));
  if (version !== customerOverviewVersion) return;

  const failed = results.filter((result) => !Array.isArray(result));
  const now = Date.now();
  const today = new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Ho_Chi_Minh" }).format(new Date());
  const active = results.flatMap((result) => Array.isArray(result) ? result : [])
    .filter(({ appointment }) => ["BOOKED", "CONFIRMED"].includes(appointment.status))
    .map((item) => ({ ...item, time: new Date(item.appointment.startTime).getTime() }))
    .sort((a, b) => a.time - b.time);
  const overdue = active.filter((item) => item.time < now);
  const dueToday = active.filter((item) => item.time >= now
    && new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Ho_Chi_Minh" }).format(item.time) === today);
  const upcoming = active.filter((item) => item.time >= now
    && item.time <= now + 7 * 24 * 60 * 60 * 1000
    && !dueToday.includes(item));
  const reminders = [...overdue, ...dueToday, ...upcoming];
  todayCount.textContent = String(dueToday.length);
  overdueCount.textContent = String(overdue.length);
  nextCount.textContent = String(upcoming.length);
  overallCount.textContent = String(reminders.length);
  list.replaceChildren();
  for (const { appointment, pet, time } of reminders.slice(0, 4)) {
    const item = element("article", undefined, "customer-reminder-item");
    const label = time < now ? "Quá hạn" : dueToday.some((entry) => entry.appointment === appointment)
      ? "Hôm nay" : "Sắp tới";
    item.append(element("span", label, "customer-reminder-tag"),
      element("strong", pet.name),
      element("span", statuses[appointment.status], "state"),
      element("p", dateTime.format(new Date(appointment.startTime))));
    if (appointment.branch) item.append(element("p", branchLabel(appointment.branch)));
    item.append(action("Mở lịch", async () => {
      await showCustomerPet(pet);
      await scrollCustomerTo("customer-appointments");
    }));
    list.append(item);
  }
  if (!reminders.length) {
    empty.append(element("span", "🐾"), element("strong", "Không có lịch nhắc sắp tới"),
      element("p", "Lịch đã đặt sẽ hiển thị tại đây."));
    list.append(empty);
  }
  if (failed.length) {
    list.append(element("p", "Một số lịch hẹn chưa tải được. " + failed[0].error.message, "warning"));
  }
}

async function scrollCustomerTo(id) {
  if (id === "customer-appointments" && !customerPet) {
    message("Chọn thú cưng hoặc thêm hồ sơ để tiếp tục.");
    setCustomerView("customer-overview-view");
    $("#customer-pets-panel").scrollIntoView({ behavior: "smooth", block: "start" });
    return;
  }
  const viewId = id === "customer-pets-panel" ? "customer-overview-view" : id;
  setCustomerView(viewId, id);
  if (viewId === "customer-vets-view") await loadCustomerVetDirectory();
  if (viewId === "customer-prices-view") {
    await loadCustomerBranches();
    await loadCustomerPrices();
  }
  if (viewId === "customer-invoices") await loadCustomerInvoices();
  if (viewId === "customer-appointments") await customerHistory();
  const target = document.getElementById(id === "customer-pets-panel" ? id : viewId);
  target.scrollIntoView({ behavior: "smooth", block: "start" });
}

function setCustomerView(viewId, activeTarget = viewId) {
  $("#customer-overview-view").hidden = viewId !== "customer-overview-view";
  $("#customer-vets-view").hidden = viewId !== "customer-vets-view";
  $("#customer-prices-view").hidden = viewId !== "customer-prices-view";
  $("#customer-appointments").hidden = viewId !== "customer-appointments";
  $("#customer-invoices").hidden = viewId !== "customer-invoices";
  for (const link of document.querySelectorAll(".customer-side-nav [data-customer-target]")) {
    const active = link.dataset.customerTarget === activeTarget;
    if (active) link.setAttribute("aria-current", "page");
    else link.removeAttribute("aria-current");
  }
}

async function toggleCustomerPet(pet) {
  if (customerPet !== pet || $("#customer-appointments").hidden) {
    if (customerPet !== pet) await showCustomerPet(pet);
    await scrollCustomerTo("customer-appointments");
    return;
  }
  customerPet = undefined;
  resetCustomerSlots();
  setCustomerView("customer-overview-view");
}

function customerPath(petCode = customerPet.petCode) {
  return "/customer/pets/" + encodeURIComponent(petCode);
}

function resetCustomerSlots() {
  calendarVersion++;
  $("#customer-slot-field").hidden = true;
  $("#customer-slots").replaceChildren();
  $("#customer-book-button").disabled = true;
}

function selectCustomerVets() {
  const booking = form("customer-booking");
  const vets = booking.elements.specialty.value === "Phẫu thuật"
    ? customerVets.filter((vet) => vet.specialties.includes("Ngoại khoa"))
    : customerVets;
  options(booking.elements.vetId, vets, (vet) => vet.name);
}

async function loadBookingVets() {
  const booking = form("customer-booking");
  const branchId = booking.elements.branchId.value;
  const branch = customerBranches.find((item) => item.id === branchId);
  const version = ++branchVetVersion;
  resetCustomerSlots();
  customerVets = [];
  selectCustomerVets();
  booking.elements.vetId.disabled = true;
  $("#customer-load-slots").disabled = true;
  $("#customer-branch-address").textContent = branch?.address ?? "";
  if (!branchId) return;
  const vets = await api("/customer/vets?" + new URLSearchParams({ branchId }));
  if (version !== branchVetVersion || branchId !== booking.elements.branchId.value) return;
  customerVets = vets;
  selectCustomerVets();
  booking.elements.vetId.disabled = false;
  $("#customer-load-slots").disabled = !vets.length;
  if (!vets.length) $("#customer-branch-address").textContent = branch.address + " · Chưa có bác sĩ nhận lịch.";
}

function bookingDetails(details) {
  const data = element("dl", undefined, "booking-details");
  for (const [label, value] of [["Dịch vụ", details.specialty], ["Chủ nuôi", details.ownerName],
    ["Số điện thoại", details.contactPhone], ["Giống vật nuôi", details.petBreed], ["Tình trạng", details.petCondition]]) {
    data.append(element("dt", label), element("dd", value));
  }
  return data;
}

async function customerHistory() {
  const pet = customerPet;
  const path = customerPath() + "/appointments";
  const appointments = await api(path);
  if (pet !== customerPet) return;
  records($("#customer-calendar"), appointments, (item) => {
    const row = [element("strong", dateTime.format(new Date(item.startTime))),
      element("span", item.branch ? branchLabel(item.branch) : "Phòng khám chính"),
      element("span", statuses[item.status] ?? item.status, "state")];
    const actions = element("div", undefined, "appointment-footer");
    if (item.status === "BOOKED" || item.status === "CONFIRMED") {
      actions.append(action("Hủy lịch", async () => {
        if (!window.confirm("Hủy lịch khám của " + pet.name + "?")) return;
        const query = item.branch ? "?" + new URLSearchParams({ branchId: item.branch.id }) : "";
        await api(path + "/" + item.id + query, { method: "PATCH" });
        if (pet === customerPet) {
          resetCustomerSlots();
          await customerHistory().catch((error) => {
            if (pet === customerPet) $("#customer-calendar").textContent = error.message;
          });
        }
        message("Đã hủy lịch khám.");
      }, "secondary cancel-appointment"));
    }
    const heading = element("div", undefined, "appointment-heading");
    heading.append(...row);
    const card = [heading];
    if (item.details) card.push(detailDisclosure("customer-appointments", [], (target) => target.append(bookingDetails(item.details))));
    card.push(actions);
    return card;
  }, "Thú cưng chưa có lịch khám.");
}

async function showCustomerPet(pet) {
  customerPet = pet;
  resetCustomerSlots();
  const booking = form("customer-booking");
  booking.elements.petBreed.value = "";
  booking.elements.petCondition.value = "";
  booking.elements.date.min = today();
  selectCustomerVets();
  booking.elements.date.value = today();
  $("#customer-calendar-title").textContent = pet.name + " · " + pet.petCode;
  $("#customer-calendar").textContent = "Đang tải lịch hẹn…";
  await Promise.all([
    loadCustomerBranches().then(() => {
      if (pet === customerPet) return loadBookingVets();
    }),
    customerHistory().catch((error) => {
      if (pet === customerPet) $("#customer-calendar").textContent = error.message;
    })
  ]);
}

async function loadCustomerInvoices() {
  const filter = $("#customer-invoice-pet");
  const field = $("#customer-invoice-date");
  if (!field.value) field.value = today();
  const date = field.value;
  const petCode = filter.value;
  const paths = petCode ? [customerPath(petCode)] : Array.from(filter.options)
    .map((option) => option.value).filter(Boolean).map((code) => customerPath(code));
  const target = $("#customer-invoice-list");
  const current = ++customerInvoiceVersion;
  const selection = date + ":" + petCode;
  if (target.dataset.selection !== selection) target.textContent = "Đang tải hóa đơn…";
  const query = new URLSearchParams({ date });
  const results = await Promise.allSettled(paths.map(async (path) =>
    (await api(path + "/invoices?" + query)).map((row) => ({ ...row, path }))));
  if (current !== customerInvoiceVersion || date !== field.value || petCode !== filter.value) return;
  const rows = results.flatMap((result) => result.status === "fulfilled" ? result.value : []);
  const error = results.find((result) => result.status === "rejected");
  rows.sort((a, b) => Date.parse(b.invoice.createdAt) - Date.parse(a.invoice.createdAt));
  const openedPath = target.querySelector("details[data-invoice-path][open]")?.dataset.invoicePath;
  records(target, rows, ({ invoice, branch, path }) => [invoiceDisclosure(invoice, path, branch)],
    error ? "Chưa tải được hóa đơn." : paths.length ? "Không có hóa đơn trong ngày này." : "Tài khoản chưa có thú cưng.");
  target.dataset.selection = selection;
  if (error) target.append(element("p", "Một số hóa đơn chưa tải được. " + error.reason.message, "warning"));
  if (openedPath) {
    const match = Array.from(target.querySelectorAll("details[data-invoice-path]")).find((row) =>
      row.dataset.invoicePath === openedPath);
    if (match) match.open = true;
  }
}

async function customerSlots() {
  const booking = form("customer-booking");
  for (const field of ["branchId", "specialty", "vetId", "date"]) {
    if (!booking.elements[field].reportValidity()) return;
  }
  resetCustomerSlots();
  const pending = calendarVersion;
  const params = new URLSearchParams({
    branchId: value(booking, "branchId"), vetId: value(booking, "vetId"), date: value(booking, "date")
  });
  const available = await api(customerPath() + "/appointments/available?" + params);
  if (pending === calendarVersion) {
    const upcoming = available.filter((slot) => new Date(slot.startTime).getTime() > Date.now());
    const target = $("#customer-slots");
    const field = $("#customer-slot-field");
    renderSlots(upcoming, target, field, $("#customer-book-button"));
    if (!upcoming.some((slot) => slot.available)) target.append(element("p", "Ngày này không còn khung giờ trống."));
  }
}

async function loadShopBranch() {
  const branch = await api("/shop/branch");
  renderShopName(branch.name);
  const target = form("shop-branch");
  target.elements.name.value = branch.name;
  target.elements.address.value = branch.address ?? "";
}

onSubmit("shop-branch", async (target) => {
  const name = value(target, "name").trim();
  const address = value(target, "address").trim();
  const branch = await api("/shop/branch", { method: "PUT", body: { name, address: address || undefined } });
  target.elements.name.value = branch.name;
  target.elements.address.value = branch.address ?? "";
  renderShopName(branch.name);
  message("Đã lưu thông tin cơ sở.");
});

function renderShopName(name) {
  const label = name?.trim() || "Phòng khám của bạn";
  $("#shop-sidebar-avatar").textContent = label.charAt(0).toUpperCase();
  $("#shop-sidebar-name").textContent = label;
  $("#shop-welcome-title").textContent = "Chào mừng trở lại, " + label;
  $("#staff-name").textContent = label;
  $("#account-avatar").textContent = label.charAt(0).toUpperCase();
}

const views = { home: loadOverview, branch: loadShopBranch, owners: loadOwners, vets: loadVets, pets: loadPets, appointments: loadBooking,
  billing: loadBilling };

async function navigate() {
  if (dashboard.hidden) return;
  const anchor = location.hash.slice(1);
  const name = Object.hasOwn(views, anchor) ? anchor : "home";
  const current = ++loadVersion;
  for (const section of document.querySelectorAll(".panel")) section.hidden = section.id !== name;
  for (const link of dashboard.querySelectorAll("nav a")) {
    if (link.hash === "#" + name) link.setAttribute("aria-current", "page");
    else link.removeAttribute("aria-current");
  }
  message("");
  try {
    await views[name]();
  } catch (error) {
    if (current === loadVersion) message(error.message, true);
  }
}

async function enterDashboard(identity) {
  session = identity;
  const isCustomer = identity.role === "CUSTOMER";
  const isShop = identity.role === "SHOP" && identity.approved;
  document.body.classList.toggle("customer-dashboard-active", isCustomer);
  document.body.classList.toggle("shop-dashboard-active", isShop);
  if (loginScreen.open) loginScreen.close();
  storefront.hidden = true;
  $("#public-nav").hidden = true;
  customerScreen.hidden = !isCustomer;
  dashboard.hidden = !isShop;
  $(".brand").href = dashboard.hidden ? "#" : "#home";
  form("logout-form").hidden = false;
  $("#staff-name").textContent = identity.username;
  const initial = identity.username.trim().charAt(0).toUpperCase() || "P";
  $("#account-avatar").textContent = initial;
  $("#account-role").textContent = identity.role === "CUSTOMER" ? "Chủ nuôi" : "Phòng khám";
  $("#shop-branch-link").hidden = !isShop;
  if (!customerScreen.hidden) {
    setCustomerView("customer-overview-view");
    renderCustomerDisplayName("");
  }
  if (!customerScreen.hidden) await run(() => Promise.all([
    loadCustomerPetTypes(), loadCustomerPets(), loadCustomerContact(), loadCustomerDisplayName()
  ]));
  if (!dashboard.hidden) {
    renderShopName();
    if (location.hash !== "#branch") await run(loadShopBranch);
    await navigate();
  }
}

async function restoreSession() {
  try {
    await enterDashboard(await api("/auth/session"));
  } catch (error) {
    if (error.status !== 401) message("Không thể kiểm tra phiên. Bạn có thể thử đăng nhập.", true);
  }
}

function loginMode(registration) {
  registering = registration;
  const shop = loginRole === "SHOP";
  const signup = shop ? "Đăng ký shop" : "Tạo tài khoản";
  const signin = shop ? "Đăng nhập shop" : "Đăng nhập";
  loginScreen.dataset.layout = "customer";
  $("#login-title").textContent = registration ? signup : signin;
  $("#login-hint").textContent = shop ? "Quản lý hồ sơ, lịch hẹn và hóa đơn của phòng khám."
    : registration ? "Tạo hồ sơ để theo dõi sức khỏe và lịch khám của thú cưng."
    : "Chào mừng bạn quay trở lại với PetClinic.";
  $("#login-brand-title").textContent = shop ? "Quản lý phòng khám của bạn" : "Hồ sơ số dành cho thú cưng của bạn";
  $("#login-brand-description").textContent = shop
    ? "Theo dõi hồ sơ, lịch hẹn và hóa đơn của phòng khám thuận tiện trên một nền tảng."
    : "Quản lý sức khỏe, lịch tiêm phòng và lịch sử y tế của thú cưng một cách an toàn, mọi lúc mọi nơi.";
  $("#login-submit").textContent = registration ? signup : "Đăng nhập";
  $("#toggle-registration").textContent = registration ? "Đã có tài khoản? Đăng nhập"
    : shop ? signup : "Chưa có tài khoản? Tạo tài khoản PetClinic";
  const target = form("login-form");
  $("#username-label-text").textContent = shop ? "Tên đăng nhập hoặc email" : "Email hoặc tên đăng nhập";
  $("#login-username").placeholder = shop ? "Tên đăng nhập hoặc email" : "Email hoặc tên đăng nhập";
  $("#username-label").hidden = registration;
  target.elements.username.required = !registration;
  $("#login-password-label").hidden = false;
  $("#login-password").type = "password";
  $("#show-login-password").setAttribute("aria-label", "Hiện mật khẩu");
  $("#show-login-password").setAttribute("aria-pressed", "false");
  target.elements.password.autocomplete = registration ? "new-password" : "current-password";
  target.elements.password.minLength = registration ? 6 : 0;
  target.elements.password.maxLength = 128;
  if (registration) target.elements.password.pattern = "(?=.*[A-Za-z])(?=.*[0-9]).{6,128}";
  else target.elements.password.removeAttribute("pattern");
  target.elements.password.inputMode = "text";
  target.elements.password.placeholder = registration ? "Ít nhất 6 ký tự, gồm chữ và số" : "";
  target.elements.password.title = registration ? "Mật khẩu cần có ít nhất 6 ký tự, gồm cả chữ và số." : "";
  $("#registration-fields").hidden = !registration;
  form("login-form").hidden = false;
  passwordResetScreen.hidden = true;
  $("#login-home").hidden = false;
  $("#password-reset-close").hidden = true;
  $("#password-reset-title").textContent = "Quên mật khẩu";
  $("#password-reset-hint").textContent = "Nhập email đã đăng ký để nhận mã xác nhận.";
  $("#password-reset-request").hidden = false;
  $("#password-reset-complete").hidden = true;
  $("#password-reset-notice").hidden = true;
  $("#registration-name-label span").textContent = shop ? "Tên shop" : "Họ và tên";
  target.elements.displayName.required = registration;
  target.elements.email.required = registration;
  target.elements.phone.required = registration;
  $("#google-auth").hidden = registration;
  $("#google-divider").hidden = registration;
  $("#forgot-password").hidden = registration;
  $("#google-profile-fields").hidden = true;
  $("#google-link-fields").hidden = true;
  $("#google-create-fields").hidden = false;
  $("#google-link-toggle").hidden = false;
  for (const field of $("#google-profile-fields").querySelectorAll("input")) field.required = false;
  $("#login-submit").hidden = false;
  $("#toggle-registration").hidden = false;
  pendingGoogleCredential = "";
  loginNotice.hidden = true;
}

function maybeRenderGoogleButton() {
  if (!googleClientId || googleButtonRendered || !window.google?.accounts?.id) return;
  const target = $("#google-signin-button");
  target.replaceChildren();
  window.google.accounts.id.initialize({
    client_id: googleClientId,
    callback: (response) => run(() => startGoogleLogin(response.credential))
  });
  window.google.accounts.id.renderButton(target, {
    theme: "outline", size: "large", shape: "rectangular", text: "continue_with",
    width: Math.max(180, Math.min(340, $("#login-form").clientWidth - 8))
  });
  googleButtonRendered = true;
}

async function loadGoogleAuthConfig() {
  const config = await api("/auth/config");
  googleClientId = config.googleClientId;
  $("#google-signin-fallback").hidden = Boolean(googleClientId);
  if (!googleClientId) return;
  const script = document.createElement("script");
  script.src = "https://accounts.google.com/gsi/client";
  script.async = true;
  script.defer = true;
  script.onload = maybeRenderGoogleButton;
  script.onerror = () => {
    if (loginScreen.open) message("Không tải được dịch vụ đăng nhập Google. Hãy thử đăng nhập bằng email.");
  };
  document.head.append(script);
}

async function startGoogleLogin(credential) {
  if (!credential) throw new Error("Google không trả về thông tin đăng nhập.");
  if (!loginScreen.open || registering || !passwordResetScreen.hidden) return;
  const role = loginRole;
  pendingGoogleCredential = credential;
  const result = await api("/auth/google", { method: "POST", body: { credential, role } });
  if (!loginScreen.open || loginRole !== role || pendingGoogleCredential !== credential) return;
  if (result.csrfToken) {
    await enterDashboard(result);
    return;
  }
  $("#google-auth").hidden = true;
  $("#google-divider").hidden = true;
  $("#username-label").hidden = true;
  $("#login-password-label").hidden = true;
  $("#forgot-password").hidden = true;
  $("#registration-fields").hidden = true;
  $("#login-submit").hidden = true;
  $("#toggle-registration").hidden = true;
  $("#google-profile-fields").hidden = false;
  if (role === "SHOP") {
    $("#google-profile-hint").textContent = "Lần đầu dùng Google? Hãy xác nhận mật khẩu của tài khoản shop để liên kết.";
    $("#login-hint").textContent = "Liên kết tài khoản shop với Google.";
    $("#google-link-username").value = result.email;
    $("#google-link-toggle").click();
    $("#google-link-password").focus();
    return;
  }
  $("#google-profile-hint").textContent = "Đăng nhập Google lần đầu. Bổ sung thông tin để tạo hồ sơ chủ nuôi.";
  $("#google-create-fields").hidden = false;
  $("#google-link-fields").hidden = true;
  $("#google-link-toggle").hidden = false;
  for (const id of ["google-profile-name", "google-profile-phone", "google-profile-address"])
    $("#" + id).required = true;
  $("#google-profile-name").value = result.displayName;
  $("#login-hint").textContent = "Hoàn tất hồ sơ chủ nuôi cho " + result.email + ".";
  $("#google-profile-phone").focus();
}

async function completeGoogleRegistration() {
  const fields = ["google-profile-name", "google-profile-phone", "google-profile-address"].map((id) => $("#" + id));
  if (!fields.every((field) => field.reportValidity())) return;
  const identity = await api("/auth/google", { method: "POST", body: {
    credential: pendingGoogleCredential,
    role: "CUSTOMER",
    displayName: $("#google-profile-name").value.trim(),
    phone: $("#google-profile-phone").value.trim(),
    address: $("#google-profile-address").value.trim()
  } });
  await enterDashboard(identity);
}

async function completeGoogleLink() {
  const username = $("#google-link-username");
  const password = $("#google-link-password");
  if (!username.reportValidity() || !password.reportValidity()) return;
  try {
    const identity = await api("/auth/google/link", { method: "POST", body: {
      credential: pendingGoogleCredential, role: loginRole, username: username.value.trim(), password: password.value
    } });
    await enterDashboard(identity);
  } finally {
    password.value = "";
  }
}

onSubmit("password-reset-request", async (target) => {
  const revision = ++passwordResetRevision;
  const email = value(target, "email").trim();
  const result = await api("/auth/password-reset", { method: "POST", body: { email, role: loginRole } });
  if (revision !== passwordResetRevision || !loginScreen.open || passwordResetScreen.hidden) return;
  passwordResetToken = result.token;
  const complete = form("password-reset-complete");
  complete.reset();
  $("#password-reset-title").textContent = "Đặt mật khẩu mới";
  $("#password-reset-hint").textContent = "Nhập mã xác nhận gồm 6 chữ số và mật khẩu mới. Mã có hiệu lực 15 phút.";
  $("#password-reset-code-label").hidden = false;
  complete.elements.code.required = true;
  complete.hidden = false;
  target.querySelector('button[type="submit"]').textContent = "Gửi mã mới";
  message("Nếu email có tài khoản, bạn sẽ nhận được mã xác nhận. Hãy kiểm tra cả thư rác.");
  complete.elements.code.focus();
});
onSubmit("password-reset-complete", async (target) => {
  const revision = passwordResetRevision;
  const body = { token: passwordResetToken, password: value(target, "password") };
  if (target.elements.code.required) body.code = value(target, "code").trim();
  await api("/auth/password-reset/complete", { method: "POST", body });
  if (revision !== passwordResetRevision || !loginScreen.open || passwordResetScreen.hidden) return;
  target.reset();
  target.hidden = true;
  form("password-reset-request").hidden = true;
  message("Mật khẩu đã được đặt lại. Bạn có thể đăng nhập bằng mật khẩu mới.");
  passwordResetToken = "";
});

for (const button of document.querySelectorAll("[data-login-role]")) {
  button.addEventListener("click", () => {
    loginRole = button.dataset.loginRole;
    if (loginRole === "CUSTOMER") {
      form("customer-booking").elements.specialty.value = button.dataset.specialty ?? "";
    }
    form("login-form").reset();
    loginMode(false);
    loginScreen.showModal();
    maybeRenderGoogleButton();
    $("#login-username").focus();
  });
}
$("#login-home").addEventListener("click", () => loginScreen.close());
$("#close-login").addEventListener("click", () => loginScreen.close());
$("#toggle-registration").addEventListener("click", () => loginMode(!registering));
$("#google-signin-fallback").addEventListener("click", () => {
  message("Đăng nhập Google chưa được cấu hình. Bạn có thể đăng nhập bằng email.", true);
});
$("#show-login-password").addEventListener("click", () => {
  const password = $("#login-password");
  const visible = password.type === "password";
  password.type = visible ? "text" : "password";
  $("#show-login-password").setAttribute("aria-label", visible ? "Ẩn mật khẩu" : "Hiện mật khẩu");
  $("#show-login-password").setAttribute("aria-pressed", String(visible));
});
loginScreen.addEventListener("close", () => {
  ++passwordResetRevision;
  passwordResetToken = "";
  form("login-form").reset();
  loginMode(false);
});
$("#forgot-password").addEventListener("click", () => {
  form("login-form").hidden = true;
  passwordResetScreen.hidden = false;
  $("#login-home").hidden = true;
  $("#password-reset-close").hidden = false;
  form("password-reset-request").reset();
  form("password-reset-complete").reset();
  form("password-reset-request").querySelector('button[type="submit"]').textContent = "Gửi mã xác nhận";
  $("#password-reset-title").textContent = "Quên mật khẩu";
  $("#password-reset-hint").textContent = "Nhập email đã đăng ký để nhận mã xác nhận.";
  $("#password-reset-request").hidden = false;
  $("#password-reset-complete").hidden = true;
  $("#password-reset-notice").hidden = true;
  form("password-reset-request").elements.email.focus();
});
$("#password-reset-close").addEventListener("click", () => {
  ++passwordResetRevision;
  passwordResetScreen.hidden = true;
  form("login-form").hidden = false;
  $("#login-home").hidden = false;
  form("password-reset-request").reset();
  form("password-reset-complete").reset();
  $("#password-reset-request").hidden = false;
  $("#password-reset-complete").hidden = true;
  $("#password-reset-notice").hidden = true;
  passwordResetToken = "";
  $("#login-username").focus();
});
$("#google-profile-submit").addEventListener("click", () => run(completeGoogleRegistration, $("#google-profile-submit")));
$("#google-link-toggle").addEventListener("click", () => {
  $("#google-create-fields").hidden = true;
  $("#google-link-fields").hidden = false;
  $("#google-link-toggle").hidden = true;
  for (const id of ["google-profile-name", "google-profile-phone", "google-profile-address"])
    $("#" + id).required = false;
  $("#google-link-username").required = true;
  $("#google-link-password").required = true;
  $("#google-link-username").focus();
});
$("#google-link-submit").addEventListener("click", () => run(completeGoogleLink, $("#google-link-submit")));

onSubmit("login-form", async (target) => {
  const body = { role: loginRole, username: value(target, "username").trim(), password: value(target, "password") };
  try {
    if (registering) {
      body.displayName = value(target, "displayName").trim();
      delete body.username;
      body.email = value(target, "email").trim();
      body.phone = value(target, "phone").trim();
      await api("/auth/register", { method: "POST", body });
      loginMode(false);
      target.elements.username.value = body.email;
      message("Đã tạo tài khoản. Bạn có thể đăng nhập ngay.");
      $("#login-password").focus();
    } else {
      await enterDashboard(await api("/auth/login", { method: "POST", body }));
    }
  } finally {
    target.elements.password.value = "";
  }
});
onSubmit("logout-form", async () => {
  await api("/auth/logout", { method: "POST" });
  history.replaceState(null, "", location.pathname + location.search);
  location.reload();
});
onSubmit("owner-search", (target) => loadOwners(value(target, "q")));
onSubmit("owner-add", async (target) => {
  await api("/owners", { method: "POST", body: Object.fromEntries(new FormData(target)) });
  target.reset();
  await loadOwners(value(form("owner-search"), "q").trim());
  message("Đã thêm chủ nuôi.");
});
$("#vet-add-toggle").addEventListener("click", () => openVetForm());
$("#vet-cancel").addEventListener("click", closeVetForm);
onSubmit("vet-form", saveVet);
onSubmit("pet-add", async (target) => {
  const data = Object.fromEntries(new FormData(target));
  data.typeId = Number(data.typeId);
  data.ownerId = Number(data.ownerId);
  const pet = await api("/pets", { method: "POST", body: data });
  target.reset();
  const result = $("#pet-qr");
  result.replaceChildren(element("h2", "Đã thêm " + pet.name), element("p", "Mã thú cưng " + pet.petCode));
  result.hidden = false;
  const image = element("img");
  image.alt = "Mã QR của " + pet.name;
  const blob = await api("/pets/" + pet.petCode + "/qr", { binary: true });
  if (qrUrl) URL.revokeObjectURL(qrUrl);
  qrUrl = URL.createObjectURL(blob);
  image.src = qrUrl;
  result.append(image);
});
onSubmit("pet-search", (target) => showPet(value(target, "code")));
onSubmit("appointment-filter", appointmentHistory);
form("appointment-filter").addEventListener("change", () => run(appointmentHistory));
for (const [id, offset] of [["appointment-today", 0], ["appointment-tomorrow", 1]]) {
  $("#" + id).addEventListener("click", () => {
    form("appointment-filter").elements.date.value = today(offset);
    run(appointmentHistory);
  });
}
onSubmit("invoice-filter", loadInvoices);
onSubmit("service-add", async (target) => {
  const added = await api("/prices", { method: "POST", body: priceInput(target) });
  target.reset();
  billingPrices.set(added.id, added);
  renderPrices();
  message("Đã thêm dịch vụ vào bảng giá.");
});
const paymentQrForm = form("payment-qr-form");
paymentQrForm.elements.image.addEventListener("change", () => run(() => selectPaymentQr(paymentQrForm.elements.image.files[0])));
$("#payment-qr-paste").addEventListener("paste", (event) => {
  event.preventDefault();
  const image = [...event.clipboardData.files].find((file) => file.type.startsWith("image/"));
  paymentQrForm.elements.image.value = "";
  run(() => {
    selectPaymentQr(image);
    if (!image) throw new Error("Hãy sao chép ảnh QR rồi dán vào ô này.");
  });
});
paymentQrForm.addEventListener("submit", (event) => {
  event.preventDefault();
  const edit = $("#payment-qr-edit");
  if (edit.hidden || edit.disabled || !pendingPaymentQr) return;
  if (!window.confirm("Dùng ảnh này làm mã QR chuyển khoản của phòng khám?")) return;
  run(async () => {
    edit.disabled = true;
    try {
      await api("/shop/payment-qr", { method: "PUT", body: pendingPaymentQr });
      paymentQrForm.reset();
      selectPaymentQr();
      await Promise.all([loadInvoices(), loadPaymentQr()]);
      $("#invoice-result").hidden = true;
      message("Đã lưu mã QR thanh toán.");
    } finally {
      edit.disabled = false;
    }
  });
});
$("#refresh-overview").addEventListener("click", () => run(loadOverview, $("#refresh-overview")));
$("#load-slots").addEventListener("click", () => run(slots, $("#load-slots")));
form("booking").addEventListener("change", (event) => {
  if (event.target.name === "startTime") return;
  invalidateSlots();
});
onSubmit("booking", async (target) => {
  const startTime = value(target, "startTime");
  if (!startTime) return;
  try {
    const created = await api("/appointments", { method: "POST", body: {
      petId: Number(value(target, "petId")), vetId: Number(value(target, "vetId")), startTime
    } });
    const filter = form("appointment-filter");
    filter.elements.date.value = clinicDate.format(new Date(created.startTime));
    if (filter.elements.status.value && filter.elements.status.value !== created.status) filter.elements.status.value = created.status;
    if (filter.elements.vetId.value && Number(filter.elements.vetId.value) !== created.vetId)
      filter.elements.vetId.value = String(created.vetId);
    message("Đã đặt lịch thành công.");
    await Promise.allSettled([slots(), appointmentHistory()]);
  } catch (error) {
    if (error.code === "SLOT_CONFLICT") {
      invalidateSlots();
      await slots().catch(() => invalidateSlots());
    }
    else $("#book-button").disabled = false;
    throw error;
  }
});
$("#customer-load-slots").addEventListener("click", () => run(customerSlots, $("#customer-load-slots")));
for (const link of document.querySelectorAll("[data-customer-target]")) {
  link.addEventListener("click", (event) => {
    event.preventDefault();
    run(() => scrollCustomerTo(link.dataset.customerTarget));
  });
}
$("#customer-add-pet-action").addEventListener("click", () => {
  $("#customer-add-pet").open = true;
  $("#customer-pets-panel").scrollIntoView({ behavior: "smooth", block: "start" });
  form("customer-pet-add").elements.name.focus({ preventScroll: true });
});
onSubmit("customer-pet-add", async (target) => {
  const body = { name: value(target, "name").trim(), birthDate: value(target, "birthDate"),
    typeId: Number(value(target, "typeId")), breed: value(target, "breed").trim() };
  const added = await api("/customer/pets", { method: "POST", body });
  target.reset();
  $("#customer-add-pet").open = false;
  await loadCustomerPets(added.petCode).catch(() => {
    message("Đã lưu thú cưng. Tải lại trang nếu chưa thấy hồ sơ mới.");
  });
  if (customerPet?.petCode === added.petCode) {
    message("Đã thêm " + added.name + ". Bạn có thể đặt lịch khám ngay.");
  }
});
$("#customer-price-branch").addEventListener("change", () => run(loadCustomerPrices));
$("#customer-invoice-date").addEventListener("change", () => run(loadCustomerInvoices));
$("#customer-invoice-pet").addEventListener("change", () => run(loadCustomerInvoices));
$("#customer-invoice-refresh").addEventListener("click", (event) => run(loadCustomerInvoices, event.currentTarget));
window.addEventListener("focus", () => {
  if (!customerScreen.hidden && !$("#customer-invoices").hidden) loadCustomerInvoices();
});
$("#customer-vet-branch").addEventListener("change", () => run(showBranchVetDirectory));
form("customer-booking").addEventListener("change", (event) => {
  if (event.target.name === "branchId") run(loadBookingVets);
  if (event.target.name === "specialty") selectCustomerVets();
  if (["specialty", "vetId", "date"].includes(event.target.name)) resetCustomerSlots();
});

async function loadCustomerContact() {
  const contact = await api("/customer/contact");
  const booking = form("customer-booking");
  if (!booking.elements.ownerName.value) booking.elements.ownerName.value = contact.name;
  if (!booking.elements.contactPhone.value) booking.elements.contactPhone.value = contact.phone;
}

function renderCustomerDisplayName(name) {
  const label = name || "Chủ nuôi";
  const initial = label.charAt(0).toUpperCase();
  $("#customer-sidebar-name").textContent = label;
  $("#customer-sidebar-avatar").textContent = initial;
  $("#customer-welcome-title").textContent = "Chào mừng trở lại, " + label;
  $("#staff-name").textContent = label;
  $("#account-avatar").textContent = initial;
  form("customer-display-name").elements.displayName.value = name;
}

async function loadCustomerDisplayName() {
  const { displayName } = await api("/customer/display-name");
  renderCustomerDisplayName(displayName);
}

onSubmit("customer-display-name", async (target) => {
  const name = value(target, "displayName").trim();
  if (!name) throw new Error("Nhập tên hiển thị.");
  const { displayName } = await api("/customer/display-name", { method: "PUT", body: { displayName: name } });
  renderCustomerDisplayName(displayName);
  message("Đã lưu tên hiển thị.");
});

onSubmit("customer-booking", async (target) => {
  const startTime = value(target, "startTime");
  if (!startTime) return;
  const pet = customerPet;
  try {
    const details = Object.fromEntries(["ownerName", "contactPhone", "petBreed", "specialty", "petCondition"]
      .map((field) => [field, value(target, field).trim()]));
    await api(customerPath() + "/appointments", {
      method: "POST", body: { branchId: value(target, "branchId"), vetId: Number(value(target, "vetId")), startTime, details }
    });
    message("Đã đặt lịch thành công. Phòng khám sẽ xác nhận lịch hẹn.");
    if (pet === customerPet) {
      target.elements.petCondition.value = "";
      resetCustomerSlots();
      await Promise.allSettled([customerSlots(), customerHistory()]);
    }
  } catch (error) {
    if (pet === customerPet) {
      if (error.code === "SLOT_CONFLICT") {
        resetCustomerSlots();
        await customerSlots().catch(resetCustomerSlots);
      } else $("#customer-book-button").disabled = false;
    }
    throw error;
  }
});
form("invoice").elements.petId.addEventListener("change", () => run(visitOptions));
form("invoice").elements.visitId.addEventListener("change", () => run(loadInvoiceVisitNotes));
$("#invoice-save-visit").addEventListener("click", () => run(async () => {
  const invoice = form("invoice");
  await saveVisitNotes(invoice.elements.visitId.value, invoice.elements.visitNotes);
}, $("#invoice-save-visit")));
onSubmit("invoice", async (target) => {
  const items = Array.from($("#prices").querySelectorAll("input"))
    .map((input) => ({ priceId: Number(input.dataset.priceId), quantity: Number(input.value) }))
    .filter((item) => item.quantity > 0);
  if (!items.length) throw new Error("Chọn số lượng cho ít nhất một dịch vụ.");
  await showInvoice(await api("/invoices", { method: "POST", body: { visitId: Number(value(target, "visitId")), items } }));
  $("#prices").replaceChildren();
  renderPrices();
  message("Đã lập hóa đơn.");
  await Promise.allSettled([loadInvoices()]);
});

window.addEventListener("hashchange", navigate);
window.addEventListener("pageshow", (event) => {
  if (event.persisted && session) location.reload();
});
const resetLink = location.hash.match(/^#reset=([A-Za-z0-9_-]{32,128})(&role=SHOP)?$/);
if (resetLink) {
  passwordResetToken = resetLink[1];
  history.replaceState(null, "", location.pathname + location.search);
  loginRole = resetLink[2] ? "SHOP" : "CUSTOMER";
  loginMode(false);
  form("login-form").hidden = true;
  passwordResetScreen.hidden = false;
  $("#login-home").hidden = true;
  $("#password-reset-close").hidden = false;
  $("#password-reset-title").textContent = "Tạo mật khẩu mới";
  $("#password-reset-hint").textContent = "Đặt mật khẩu mới cho tài khoản của bạn.";
  $("#password-reset-code-label").hidden = true;
  form("password-reset-complete").elements.code.required = false;
  $("#password-reset-request").hidden = true;
  $("#password-reset-complete").hidden = false;
  loginScreen.showModal();
}
loadGoogleAuthConfig().catch((error) => console.error("Could not load Google sign-in configuration.", error));
if (!resetLink) restoreSession();
