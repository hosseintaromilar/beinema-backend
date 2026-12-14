#!/bin/sh
set -eu

env_file=/opt/beinema/api.test.env
cp "$env_file" "$env_file.before-workflow-isolation-20261214"
chmod 600 "$env_file.before-workflow-isolation-20261214"

set_env() {
    name="$1"
    value="$2"
    if grep -q "^${name}=" "$env_file"; then
        sed -i "s|^${name}=.*|${name}=${value}|" "$env_file"
    else
        printf '%s=%s\n' "$name" "$value" >> "$env_file"
    fi
}

set_env METIS_WORKFLOW_ID_OVERRIDES 'f3652328-11a4-4ea5-9d62-458631855cc7:114e61e3-81e3-4a93-8a9b-228d3553c651,21f80899-1667-4fe3-8d69-b7e98a7d015c:114e61e3-81e3-4a93-8a9b-228d3553c651,2a31c5a8-503a-4590-bb5a-fbb3107278ce:f0e0b4a2-6f8a-408d-a8a0-ea53f63e7370,00f32c71-539e-4b87-871b-5dbb0f7bd59c:475a3d4e-e687-42c2-b4b2-d5503d659527,2df79424-556e-4215-92d5-28f51ffaff1f:f2b012ae-9956-4ef0-9497-ea32cf276335,5ffd2576-20df-422d-af61-f9d1dfff8d4a:fc755aaa-7019-4cc3-9ad3-89da1a1bfb35,9f27a118-8685-4072-8d43-85b509dcf71e:40b35241-3501-42a0-8836-b56828f7a5af,aaae50b5-17aa-4738-99ab-84849a31563d:f2fb51af-7a17-4b54-865d-e74fff8dedb7,f2991e55-f5b2-4d50-a0c6-8744205d046d:7ad5fb31-7d28-4ba2-acb3-3dee0ee5e850'
set_env METIS_GUIDE_BOT_ID f2fb51af-7a17-4b54-865d-e74fff8dedb7
set_env METIS_INSIGHT_BOT_ID 7ad5fb31-7d28-4ba2-acb3-3dee0ee5e850

chmod 600 "$env_file"
printf 'Metis test workflow mapping and bot IDs configured.\n'
