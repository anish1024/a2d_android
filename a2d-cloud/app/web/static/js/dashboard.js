// A2D Cloud Dashboard - task list with expandable activities + export/import
const A2D_API_BASE = '/v1/sync';
const A2D_AUTH_BASE = '/v1/auth';
const A2D_TOKEN_KEY = 'tokens';

function getToken() {
    return localStorage.getItem(A2D_TOKEN_KEY);
}

// Decode JWT payload safely (handles padding)
function b64urlDecode(str) {
    const s = str.replace(/-/g, '+').replace(/_/g, '/');
    s += '='.repeat((4 - (s.length % 4)) % 4);
    return atob(s);
}

// Fetch user info (name/email) from /me endpoint
async function fetchUserInfo() {
    const token = getToken();
    if (!token) return;
    try {
        const data = await apiGetWithBase(A2D_AUTH_BASE, '/me');
        const name = data.name || data.email || '';
        const span = document.getElementById('userId');
        span.textContent = `Welcome ${name}!!`;
    } catch (e) {
        console.warn('Failed to fetch user info', e);
    }
}

// Export sample JSON with correct schema for import
function exportSampleJson() {
    const now = Date.now();
    const sampleData = {
        "format": "a2d.tasks",
        "formatVersion": 1,
        "tasks": [
            {
                "syncId": "1",
                "taskName": "Sample Task 1",
                "description": "This is a sample task description.",
                "priority": 1,
                "context": "Sample context",
                "achieved": false,
                "creationTime": "2023-01-01T00:00:00Z",
                "updatedAt": now,
                "deleted": false,
                "activities": [
                    {
                        "syncId": "101",
                        "taskId": "1",
                        "description": "Sample activity",
                        "achieved": false,
                        "updatedAt": now,
                        "deleted": false
                    }
                ]
            },
            {
                "syncId": "2",
                "taskName": "Sample Task 2",
                "description": "Another sample task.",
                "priority": 2,
                "context": "Sample context 2",
                "achieved": true,
                "creationTime": "2023-01-02T00:00:00Z",
                "updatedAt": now,
                "deleted": false,
                "activities": []
            }
        ]
    };
    const blob = new Blob([JSON.stringify(sampleData, null, 2)], {type: 'application/json'});
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = 'sample_tasks.json';
    a.click();
    URL.revokeObjectURL(url);
}

// Logout function
function logout() {
    localStorage.removeItem(A2D_TOKEN_KEY);
    window.location.href = '/login';
}

// API helpers
async function apiGet(path, params) {
    const qs = params ? '?' + new URLSearchParams(params).toString() : '';
    const resp = await fetch(`${A2D_API_BASE}${path}${qs}`, {
        headers: { 'Authorization': `Bearer ${getToken()}` }
    });
    if (!resp.ok) {
        throw new Error(`API error ${resp.status}`);
    }
    return resp.json();
}

async function apiGetWithBase(base, path, params) {
    const qs = params ? '?' + new URLSearchParams(params).toString() : '';
    const resp = await fetch(`${base}${path}${qs}`, {
        headers: { 'Authorization': `Bearer ${getToken()}` }
    });
    if (!resp.ok) {
        throw new Error(`API error ${resp.status}`);
    }
    return resp.json();
}

async function apiDownload(path) {
    const resp = await fetch(`${A2D_API_BASE}${path}`, {
        headers: { 'Authorization': `Bearer ${getToken()}` }
    });
    if (!resp.ok) {
        throw new Error(`API error ${resp.status}`);
    }
    const blob = await resp.blob();
    const url = window.URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `a2d-tasks-${new Date().toISOString().slice(0, 10)}.json`;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    window.URL.revokeObjectURL(url);
}

async function apiPostImport(file) {
    const formData = new FormData();
    formData.append('file', file);
    const resp = await fetch(`${A2D_API_BASE}/import?dry_run=false&on_conflict=skip`, {
        method: 'POST',
        headers: { 'Authorization': `Bearer ${getToken()}` },
        body: formData
    });
    if (!resp.ok) {
        const txt = await resp.text();
        throw new Error(`Import failed: ${txt}`);
    }
    return resp.json();
}

async function doExport() {
    try {
        await apiDownload('/export?format=json&includeDeleted=false');
        toast('Export downloaded');
    } catch (e) {
        toast(`Export failed: ${e.message}`);
    }
}

async function doImportFile(file) {
    try {
        const report = await apiPostImport(file);
        toast(`Import complete — created: ${report.wouldCreate}, updated: ${report.wouldUpdate}, skipped: ${report.wouldSkip}. Android will sync on next sync.`);
        loadTasks();
    } catch (e) {
        toast(`Import failed: ${e.message}`);
    }
}

async function loadTasks() {
    try {
        const data = await apiGet('/tasks');
        const tasks = data.tasks || [];
        renderTasks(tasks);
        document.getElementById('subtitle').textContent = tasks.length ? `${tasks.length} task(s)` : 'No tasks found';
        document.getElementById('errorMsg').style.display = 'none';
    } catch (e) {
        document.getElementById('subtitle').textContent = 'Failed to load tasks';
        const errMsg = document.getElementById('errorMsg');
        errMsg.textContent = e.message;
        errMsg.style.display = 'block';
        console.error('loadTasks error:', e);
    }
}

function toast(msg) {
    const t = document.getElementById('toast');
    t.textContent = msg;
    t.classList.add('show');
    setTimeout(() => t.classList.remove('show'), 4000);
}

function formatDate(ts) {
    if (!ts) return '—';
    const d = new Date(ts);
    return isNaN(d.getTime()) ? '—' : d.toLocaleDateString();
}

function escapeHtml(str) {
    const div = document.createElement('div');
    div.textContent = str ?? '';
    return div.innerHTML;
}

function renderTasks(tasks) {
    const tbody = document.getElementById('taskTableBody');
    tbody.innerHTML = '';
    for (const task of tasks) {
        const tr = document.createElement('tr');
        tr.className = 'task-row';
        tr.dataset.taskSyncId = task.syncId;

        const cells = [];

        cells.push(
            `<td class="task-name"><strong>${escapeHtml(task.taskName)}</strong></td>`
        );
        cells.push(`<td>${escapeHtml(task.description || '')}</td>`);
        cells.push(`<td>${task.priority ?? 1}</td>`);
        cells.push(`<td>${escapeHtml(task.context || 'No Context')}</td>`);
        cells.push(`<td>${task.achieved ? 'Yes' : 'No'}</td>`);
        cells.push(`<td>${formatDate(task.updatedAt)}</td>`);

        if (task.activities && task.activities.length > 0) {
            cells.push(`<td><button class="icon-btn" onclick="toggleActivities('${task.syncId}')" title="Activities">→</button></td>`);
            // Note: activity rows are shown in the sub-table toggled by click,
            // NOT rendered here — to avoid duplicating data in the main table.
        } else {
            cells.push('<td style="color:#666;font-size:0.9em;">N.A.</td>');
        }

        tr.innerHTML = cells.join('');
        tr.querySelector('.task-name').style.cursor = 'pointer';
        tbody.appendChild(tr);
    }
}

async function toggleActivities(taskSyncId) {
    const existing = document.querySelector(`.activity-subtable[data-task-id="${taskSyncId}"]`);
    if (existing) {
        existing.remove();
        return;
    }

    try {
        const task = await apiGet(`/tasks/${taskSyncId}`);
        const activities = task.activities || [];
        const container = document.querySelector(`.task-row[data-task-sync-id="${taskSyncId}"]`);
        if (!container) throw new Error('Task row not found');

        let subHtml = '';
        if (activities.length === 0) {
            subHtml = `<td colspan="6" style="color:#666;font-size:0.9em;">N.A.</td>`;
        } else {
            const rowsHtml = activities.map(a => `
                <tr>
                    <td>${escapeHtml(a.description)}</td>
                    <td>${a.achieved ? 'Yes' : 'No'}</td>
                </tr>
            `).join('');
            subHtml = `
                <td colspan="6">
                    <table class="activity-subtable-inner">
                        <thead>
                            <tr>
                                <th>Activity</th>
                                <th>Achieved</th>
                            </tr>
                        </thead>
                        <tbody>
                            ${rowsHtml}
                        </tbody>
                    </table>
                </td>
            `;
        }

        const sub = document.createElement('tr');
        sub.className = 'activity-subtable';
        sub.dataset.taskId = taskSyncId;
        sub.innerHTML = subHtml;

        container.insertAdjacentHTML('afterend', sub.outerHTML);
    } catch (e) {
        toast(`Failed to load activities: ${e.message}`);
    }
}

function escapeHtml(str) {
    const div = document.createElement('div');
    div.textContent = str ?? '';
    return div.innerHTML;
}

// Wire controls
document.getElementById('exportBtn').addEventListener('click', doExport);
document.getElementById('sampleBtn').addEventListener('click', exportSampleJson);
document.getElementById('logoutBtn').addEventListener('click', logout);

const importFile = document.getElementById('importFile');
const importBtn = document.getElementById('importBtn');
importBtn.addEventListener('click', () => {
    importFile.value = '';
    importFile.click();
});
importFile.addEventListener('change', async (e) => {
    const file = e.target.files && e.target.files[0];
    if (file) {
        await doImportFile(file);
    }
});

// Init page
document.addEventListener('DOMContentLoaded', async () => {
    const token = getToken();
    if (!token) {
        window.location.href = '/login';
        return;
    }
    await loadTasks();
    await fetchUserInfo();
});
