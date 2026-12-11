-- PULLED, LOCAL or ON_POD_START; rows from before were all pulled through docker
alter table container_run_images
    add column pull_state varchar(255);

update container_run_images
set pull_state = case when local_only then 'LOCAL' else 'PULLED' end
where error is null;

alter table container_run_images
    add constraint container_run_images_pull_state_check
        check ((pull_state in ('PULLED','LOCAL','ON_POD_START')));
